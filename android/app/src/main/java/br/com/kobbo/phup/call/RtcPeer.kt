package br.com.kobbo.phup.call

import android.content.Context
import android.media.AudioAttributes
import br.com.kobbo.phup.data.RelayDto
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule

/** Monta as conexões de áudio. O motor é carregado só na primeira chamada. */
class RtcEngine(private val context: Context) {
    private val factory by lazy {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
        val voice = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val audio = JavaAudioDeviceModule.builder(context).setAudioAttributes(voice).createAudioDeviceModule()
        PeerConnectionFactory.builder().setAudioDeviceModule(audio).createPeerConnectionFactory()
    }

    fun open(relay: RelayDto, onConnected: (Boolean) -> Unit): CallPeer = RtcPeer(factory, relay, onConnected)
}

private class RtcPeer(factory: PeerConnectionFactory, relay: RelayDto, private val onConnected: (Boolean) -> Unit) : CallPeer {
    /** Que caminhos até este aparelho já apareceram. O do nosso servidor costuma ser o último. */
    private enum class Paths { None, Direct, Relay }

    private val paths = MutableStateFlow(Paths.None)
    private val source = factory.createAudioSource(MediaConstraints())
    private val track = factory.createAudioTrack("voz", source)
    private val connection: PeerConnection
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
        connection = factory.createPeerConnection(config, Observer()) ?: throw CallException("sem conexão de áudio")
        connection.addTrack(track, listOf("phup"))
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

    override fun close() {
        if (closed) return
        closed = true
        connection.dispose()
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
                PeerConnection.PeerConnectionState.CONNECTED -> onConnected(true)
                PeerConnection.PeerConnectionState.DISCONNECTED, PeerConnection.PeerConnectionState.FAILED -> onConnected(false)
                else -> Unit
            }
        }

        override fun onIceCandidate(candidate: IceCandidate) {
            if (" typ relay" in candidate.sdp) paths.value = Paths.Relay else paths.compareAndSet(Paths.None, Paths.Direct)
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

    private companion object {
        const val GATHERING = 3_000L
        const val NETWORK = 5_000L
    }
}
