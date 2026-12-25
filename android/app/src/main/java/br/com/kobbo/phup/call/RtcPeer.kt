package br.com.kobbo.phup.call

import android.content.Context
import android.media.AudioAttributes
import br.com.kobbo.phup.data.ApiJson
import br.com.kobbo.phup.data.RelayDto
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraEnumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule

/** Leva as imagens de uma câmera para quem estiver mostrando. */
class Feed : VideoSink {
    private val screens = CopyOnWriteArraySet<VideoSink>()

    fun add(screen: VideoSink) = screens.add(screen)
    fun remove(screen: VideoSink) = screens.remove(screen)
    override fun onFrame(frame: VideoFrame) = screens.forEach { it.onFrame(frame) }
}

/** O que os aparelhos contam um ao outro pela própria conexão, já cifrada. */
@Serializable
private class PeerNote(val camera: Boolean = false)

/** Monta as conexões de som e imagem. O motor é carregado só na primeira chamada. */
class RtcEngine(private val context: Context) {
    /** Por onde a câmera, o vídeo e a tela trocam imagens sem copiar. */
    private val graphics by lazy { EglBase.create() }
    val egl: EglBase.Context get() = graphics.eglBaseContext
    val mine = Feed()
    val theirs = Feed()

    private val factory by lazy {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
        val voice = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val audio = JavaAudioDeviceModule.builder(context).setAudioAttributes(voice).createAudioDeviceModule()
        PeerConnectionFactory.builder().setAudioDeviceModule(audio)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl, true, false))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl))
            .createPeerConnectionFactory()
    }

    fun open(relay: RelayDto, events: PeerEvents): CallPeer = RtcPeer(context, this, factory, relay, events)
}

private class RtcPeer(
    private val context: Context,
    private val engine: RtcEngine,
    factory: PeerConnectionFactory,
    relay: RelayDto,
    private val events: PeerEvents,
) : CallPeer {
    /** Que caminhos até este aparelho já apareceram. O do nosso servidor costuma ser o último. */
    private enum class Paths { None, Direct, Relay }

    private val paths = MutableStateFlow(Paths.None)
    private val source = factory.createAudioSource(MediaConstraints())
    private val track = factory.createAudioTrack("voz", source)

    // A imagem entra em toda chamada, vazia até alguém ligar a câmera. Assim, ligar no meio da conversa não exige combinar nada.
    private val pictures = factory.createVideoSource(false)
    private val pictureTrack = factory.createVideoTrack("video", pictures)
    private val connection: PeerConnection
    private val notes: DataChannel?
    private var received: VideoTrack? = null
    private var camera: CameraVideoCapturer? = null
    private var cameraFrames: SurfaceTextureHelper? = null
    private var filming = false
    private var front = true
    private var closed = false

    init {
        val servers = relay.urls.map {
            PeerConnection.IceServer.builder(it).setUsername(relay.username).setPassword(relay.password).createIceServer()
        }
        val config = PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            // Na primeira chamada, o Android pode demorar a contar que redes existem. E, no meio de uma
            // conversa, a troca do Wi-Fi pelo 4G abre um caminho novo sem precisar combinar nada.
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        connection = factory.createPeerConnection(config, Observer()) ?: throw CallException("sem conexão")
        connection.addTrack(track, listOf("phup"))
        connection.addTrack(pictureTrack, listOf("phup"))
        pictureTrack.addSink(engine.mine)
        // Os dois lados abrem o mesmo canal, por número. As versões sem vídeo não o conhecem e seguem só com a voz.
        notes = connection.createDataChannel("avisos", DataChannel.Init().apply {
            negotiated = true
            id = 0
        })
        notes?.registerObserver(NoteObserver(notes))
    }

    override suspend fun offer(restart: Boolean): String {
        val wanted = MediaConstraints()
        if (restart) wanted.mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        return publish(created { connection.createOffer(it, wanted) })
    }

    override suspend fun answer(offer: String): String {
        applied { connection.setRemoteDescription(it, SessionDescription(SessionDescription.Type.OFFER, offer)) }
        return publish(created { connection.createAnswer(it, MediaConstraints()) })
    }

    override suspend fun accept(answer: String) =
        applied { connection.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) }

    /** Espera os caminhos até o aparelho e manda todos de uma vez, em uma mensagem só. */
    private suspend fun publish(description: SessionDescription): String {
        paths.value = Paths.None
        applied { connection.setLocalDescription(it, description) }
        withTimeoutOrNull(GATHERING) { paths.first { it == Paths.Relay } }
        withTimeoutOrNull(NETWORK) { paths.first { it != Paths.None } } ?: throw CallException("sem rede")
        return connection.localDescription?.description ?: throw CallException("sem descrição da conexão")
    }

    override fun mute(muted: Boolean) {
        if (!closed) track.setEnabled(!muted)
    }

    override fun camera(on: Boolean) {
        if (closed || on == filming) return
        if (on) {
            if (!openCamera()) return events.cameraFailed()
            camera?.startCapture(WIDTH, HEIGHT, FRAMES)
        } else {
            stopCamera()
        }
        filming = on
        tellCamera()
    }

    private fun openCamera(): Boolean {
        if (camera != null) return true
        val cameras = cameras()
        val name = cameras.deviceNames.run { find(cameras::isFrontFacing) ?: firstOrNull() } ?: return false
        val opened = cameras.createCapturer(name, CameraObserver()) ?: return false
        val frames = SurfaceTextureHelper.create("camera", engine.egl) ?: return false
        opened.initialize(frames, context, pictures.capturerObserver)
        camera = opened
        cameraFrames = frames
        front = cameras.isFrontFacing(name)
        events.flipped(front)
        return true
    }

    private fun cameras(): CameraEnumerator = if (Camera2Enumerator.isSupported(context)) Camera2Enumerator(context) else Camera1Enumerator(true)

    private fun stopCamera() = try {
        camera?.stopCapture()
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    }

    override fun flipCamera() {
        if (closed || !filming) return
        val cameras = cameras()
        // A primeira de cada lado é a principal; as outras costumam ser grande-angular ou zoom.
        val other = cameras.deviceNames.find { cameras.isFrontFacing(it) != front } ?: return
        camera?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFront: Boolean) {
                front = isFront
                events.flipped(isFront)
            }

            override fun onCameraSwitchError(error: String?) = Unit
        }, other)
    }

    override fun tellCamera() {
        if (closed || notes?.state() != DataChannel.State.OPEN) return
        val note = ApiJson.encodeToString(PeerNote(filming)).toByteArray()
        notes.send(DataChannel.Buffer(ByteBuffer.wrap(note), false))
    }

    /** Sem um teto, o vídeo gastaria toda a rede móvel e o nosso repasse. */
    private fun limitVideo() {
        val sender = connection.senders.find { it.track()?.kind() == "video" } ?: return
        val wanted = sender.parameters ?: return
        wanted.degradationPreference = RtpParameters.DegradationPreference.BALANCED
        for (encoding in wanted.encodings) encoding.maxBitrateBps = MAX_BITS
        sender.parameters = wanted
    }

    override fun close() {
        if (closed) return
        closed = true
        stopCamera()
        camera?.dispose()
        cameraFrames?.dispose()
        notes?.unregisterObserver()
        notes?.dispose()
        connection.dispose()
        pictureTrack.dispose()
        pictures.dispose()
        track.dispose()
        source.dispose()
    }

    private suspend fun created(start: (SdpObserver) -> Unit): SessionDescription = suspendCancellableCoroutine { waiting ->
        start(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) = waiting.resume(description)
            override fun onCreateFailure(error: String?) = waiting.resumeWithException(CallException(error.orEmpty()))
            override fun onSetSuccess() = Unit
            override fun onSetFailure(error: String?) = Unit
        })
    }

    private suspend fun applied(start: (SdpObserver) -> Unit): Unit = suspendCancellableCoroutine { waiting ->
        start(object : SdpObserver {
            override fun onSetSuccess() = waiting.resume(Unit)
            override fun onSetFailure(error: String?) = waiting.resumeWithException(CallException(error.orEmpty()))
            override fun onCreateSuccess(description: SessionDescription) = Unit
            override fun onCreateFailure(error: String?) = Unit
        })
    }

    private inner class Observer : PeerConnection.Observer {
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    limitVideo()
                    events.connected(true)
                }
                PeerConnection.PeerConnectionState.DISCONNECTED, PeerConnection.PeerConnectionState.FAILED -> events.connected(false)
                else -> Unit
            }
        }

        override fun onIceCandidate(candidate: IceCandidate) {
            if (" typ relay" in candidate.sdp) paths.value = Paths.Relay else paths.compareAndSet(Paths.None, Paths.Direct)
        }

        override fun onTrack(transceiver: RtpTransceiver) {
            val video = transceiver.receiver.track() as? VideoTrack ?: return
            if (received != null) return
            received = video
            video.addSink(engine.theirs)
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    private inner class NoteObserver(private val channel: DataChannel) : DataChannel.Observer {
        override fun onStateChange() {
            if (channel.state() == DataChannel.State.OPEN) events.ready()
        }

        override fun onMessage(buffer: DataChannel.Buffer) {
            if (buffer.data.remaining() > MAX_NOTE) return
            val text = ByteArray(buffer.data.remaining()).also(buffer.data::get).decodeToString()
            try {
                events.theirCamera(ApiJson.decodeFromString<PeerNote>(text).camera)
            } catch (_: SerializationException) {
                // Algo de uma versão mais nova.
            }
        }

        override fun onBufferedAmountChange(previous: Long) = Unit
    }

    private inner class CameraObserver : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(error: String?) = events.cameraFailed()
        override fun onCameraDisconnected() = events.cameraFailed()
        override fun onCameraFreezed(error: String?) = events.cameraFailed()
        override fun onCameraOpening(name: String?) = Unit
        override fun onFirstFrameAvailable() = Unit
        override fun onCameraClosed() = Unit
    }

    private companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
        const val FRAMES = 30
        const val MAX_BITS = 1_200_000
        const val MAX_NOTE = 1_024
        const val GATHERING = 3_000L
        const val NETWORK = 5_000L
    }
}
