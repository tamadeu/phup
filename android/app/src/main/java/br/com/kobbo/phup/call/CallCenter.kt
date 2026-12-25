package br.com.kobbo.phup.call

import br.com.kobbo.phup.data.CallNote
import br.com.kobbo.phup.data.CallOutcome
import br.com.kobbo.phup.data.CallRecord
import br.com.kobbo.phup.data.CallSignal
import br.com.kobbo.phup.data.CallStep
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.RelayDto
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class Phase { Calling, Incoming, Connecting, Active, Reconnecting, Ended }

data class CallState(
    val id: String,
    val contact: Contact,
    val outgoing: Boolean,
    val phase: Phase,
    val startedAt: Long,
    /** Quando a conversa começou, no relógio de [CallCenter]. */
    val activeSince: Long? = null,
    val muted: Boolean = false,
    val speaker: Boolean = false,
    /** Teve vídeo em algum momento, ou foi pedida assim. */
    val video: Boolean = false,
    /** A pessoa quer mostrar a câmera. Com a tela fechada, a imagem para mesmo assim. */
    val camera: Boolean = false,
    val front: Boolean = true,
    val theirCamera: Boolean = false,
    /** O app do outro lado também sabe usar vídeo. */
    val canVideo: Boolean = false,
    /** A câmera não abriu, ou outro app a tomou. */
    val cameraFailed: Boolean = false,
    val outcome: CallOutcome? = null,
    /** Lugar do convite na fila do servidor. */
    val serverId: Long = 0,
) {
    val live get() = phase != Phase.Ended
}

/** A conexão de som e imagem com o outro aparelho. */
interface CallPeer {
    /** Com [restart], procura outro caminho para uma conexão que já existe. */
    suspend fun offer(restart: Boolean): String
    suspend fun answer(offer: String): String
    suspend fun accept(answer: String)
    fun mute(muted: Boolean)
    fun camera(on: Boolean)
    fun flipCamera()

    /** Conta ao outro lado, pela própria conexão, se a câmera está ligada. */
    fun tellCamera()
    fun close()
}

/** O que acontece na conexão. Pode chegar de qualquer thread. */
interface PeerEvents {
    fun connected(on: Boolean)

    /** O caminho para [CallPeer.tellCamera] abriu. */
    fun ready()
    fun theirCamera(on: Boolean)
    fun flipped(front: Boolean)
    fun cameraFailed()
}

/** O aparelho não conseguiu montar a conexão. */
class CallException(message: String) : Exception(message)

/**
 * A chamada em andamento, uma por vez. O [scope] precisa rodar uma coisa por vez.
 *
 * Os dois aparelhos se combinam por mensagens cifradas de ponta a ponta. Como a impressão digital
 * das chaves do som e da imagem vai dentro delas, ninguém no caminho consegue se passar pelo outro lado.
 */
class CallCenter(
    private val scope: CoroutineScope,
    accounts: Flow<ChatRepository?>,
    private val newPeer: (relay: RelayDto, events: PeerEvents) -> CallPeer,
    /** Se há um fone ligado, o vídeo não passa o som para o viva-voz. */
    private val headset: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<CallState?>(null)
    val state = _state.asStateFlow()

    private var repository: ChatRepository? = null
    private var peer: CallPeer? = null
    private var offer: String? = null
    private var timer: Job? = null
    private var setup: Job? = null

    /** As telas que mostram a chamada. Ao trocar uma pela outra, a nova abre antes de a antiga fechar. */
    private val screens = mutableSetOf<Any>()
    private val onScreen get() = screens.isNotEmpty()

    init {
        scope.launch {
            accounts.collectLatest { account ->
                abandon()
                repository = account
                account?.callSignals?.collect(::onSignal)
            }
        }
    }

    /** [camera] é falso em uma chamada de vídeo de quem não liberou a câmera. */
    fun call(chatId: String, video: Boolean = false, camera: Boolean = video) = scope.launch {
        if (_state.value?.live == true) return@launch
        val contact = repository?.chats?.value?.find { it.contact.id == chatId }?.contact ?: return@launch
        if (contact.isGroup || contact.isSelf) return@launch
        reset()
        val id = UUID.randomUUID().toString()
        _state.value = CallState(id, contact, outgoing = true, Phase.Calling, clock(), speaker = video && !headset(), video = video, camera = camera)
        expire(NO_ANSWER) { finish(CallOutcome.Missed, tell = "missed") }
        connect(id) {
            it.offer(restart = false).also { sdp -> send(CallStep.Offer, sdp = sdp, video = video) }
        }
    }

    fun answer(camera: Boolean = false) = scope.launch {
        val call = _state.value?.takeIf { it.phase == Phase.Incoming } ?: return@launch
        val offer = offer ?: return@launch
        _state.value = call.copy(phase = Phase.Connecting, camera = camera, video = call.video || camera, speaker = call.video && !headset())
        expire(CONNECT) { finish(CallOutcome.Failed, tell = "failed") }
        connect(call.id) {
            it.answer(offer).also { sdp -> send(CallStep.Answer, sdp = sdp) }
        }
    }

    /** Recusa, desiste ou desliga, conforme o momento. */
    fun hangUp() = scope.launch {
        val call = _state.value?.takeIf { it.live } ?: return@launch
        when {
            call.phase == Phase.Incoming -> finish(CallOutcome.Declined, tell = "declined")
            call.activeSince != null -> finish(CallOutcome.Answered, tell = "hangup")
            call.phase == Phase.Connecting -> finish(CallOutcome.Failed, tell = "hangup")
            else -> finish(CallOutcome.Missed, tell = "hangup")
        }
    }

    fun mute(muted: Boolean) {
        scope.launch { peer?.mute(muted) }
        _state.update { it?.copy(muted = muted) }
    }

    fun speaker(on: Boolean) = _state.update { it?.copy(speaker = on) }

    fun camera(on: Boolean) = scope.launch {
        val call = _state.value?.takeIf { it.live && it.phase != Phase.Incoming } ?: return@launch
        if (on == call.camera) return@launch
        // Quem liga a câmera está olhando para a tela. Se quem ligou foi o outro lado, o som fica como estava:
        // o celular pode estar na orelha.
        _state.update { it?.copy(camera = on, video = it.video || on, cameraFailed = false, speaker = it.speaker || (on && !headset())) }
        film()
    }

    fun flipCamera() = scope.launch { peer?.flipCamera() }

    /** Fora da tela, a câmera para. */
    fun onScreen(screen: Any, shown: Boolean) = scope.launch {
        if (shown) screens += screen else screens -= screen
        film()
    }

    private fun film() {
        peer?.camera(onScreen && _state.value?.let { it.live && it.camera } == true)
    }

    private fun connect(id: String, talk: suspend (CallPeer) -> Unit) {
        setup = scope.launch {
            try {
                val relay = repository!!.relay()
                val new = newPeer(relay, events(id))
                peer = new
                new.mute(_state.value?.muted == true)
                film()
                talk(new)
            } catch (_: IOException) {
                finish(CallOutcome.Failed, tell = "failed")
            } catch (_: CallException) {
                finish(CallOutcome.Failed, tell = "failed")
            }
        }
    }

    private fun events(id: String) = object : PeerEvents {
        private fun during(action: (CallState) -> Unit) {
            scope.launch { _state.value?.takeIf { it.live && it.id == id }?.let(action) }
        }

        override fun connected(on: Boolean) = during { onConnected(it, on) }
        override fun ready() = during { peer?.tellCamera() }
        override fun theirCamera(on: Boolean) = during {
            _state.update { it?.copy(theirCamera = on, canVideo = true, video = it.video || on) }
        }
        override fun flipped(front: Boolean) = during { _state.update { it?.copy(front = front) } }
        override fun cameraFailed() = during {
            // Com o app fora da tela, o próprio Android a desliga, e ela volta depois.
            if (onScreen) {
                _state.update { it?.copy(camera = false, cameraFailed = true) }
                film()
            }
        }
    }

    private suspend fun onSignal(signal: CallSignal) {
        val call = _state.value?.takeIf { it.live }
        val same = call != null && call.id == signal.note.id && call.contact.id == signal.chatId
        when (signal.step) {
            CallStep.Offer -> when {
                same -> renew(signal.note.sdp)
                call == null -> ring(signal)
                call.contact.id == signal.chatId && call.phase == Phase.Calling -> {
                    // Os dois ligaram ao mesmo tempo: vale a chamada de menor id, nos dois aparelhos.
                    if (signal.note.id < call.id) {
                        ring(signal, asked = call.video)
                        answer(call.camera)
                    }
                }
                else -> {
                    repository?.sendCallSignal(signal.chatId, CallStep.End, CallNote(signal.note.id, reason = "busy"))
                    record(signal.chatId, signal.note.id, outgoing = false, CallOutcome.Missed, 0, clock(), signal.serverId, signal.note.video)
                }
            }
            CallStep.Answer -> if (same && call.outgoing) {
                if (call.phase == Phase.Calling) {
                    _state.value = call.copy(phase = Phase.Connecting)
                    expire(CONNECT) { finish(CallOutcome.Failed, tell = "failed") }
                }
                attempt { peer?.accept(signal.note.sdp) }
            }
            CallStep.End -> if (same) {
                finish(
                    when {
                        call.activeSince != null -> CallOutcome.Answered
                        signal.note.reason == "declined" -> CallOutcome.Declined
                        signal.note.reason == "busy" -> CallOutcome.Busy
                        call.phase == Phase.Connecting || (call.outgoing && signal.note.reason == "failed") -> CallOutcome.Failed
                        else -> CallOutcome.Missed
                    },
                    tell = null,
                )
            }
        }
    }

    /** [asked]: a pessoa daqui também estava ligando com vídeo. */
    private fun ring(signal: CallSignal, asked: Boolean = false) {
        val contact = repository?.chats?.value?.find { it.contact.id == signal.chatId }?.contact ?: return
        reset()
        offer = signal.note.sdp
        _state.value = CallState(signal.note.id, contact, outgoing = false, Phase.Incoming, clock(), serverId = signal.serverId, video = signal.note.video || asked)
        // Quem ligou desiste antes; isto só vale se o aviso dele se perder.
        expire(NO_ANSWER + 10_000) { finish(CallOutcome.Missed, tell = null) }
    }

    /** O outro lado mudou de rede e procura um caminho novo. */
    private suspend fun renew(sdp: String) = attempt {
        val answer = peer?.answer(sdp) ?: return@attempt
        send(CallStep.Answer, sdp = answer)
    }

    private fun onConnected(call: CallState, connected: Boolean) {
        if (connected) {
            timer?.cancel()
            _state.value = call.copy(phase = Phase.Active, activeSince = call.activeSince ?: clock())
        } else if (call.phase == Phase.Active) {
            _state.value = call.copy(phase = Phase.Reconnecting)
            timer?.cancel()
            timer = scope.launch {
                withTimeoutOrNull(RECOVERY) {
                    // Uma falha curta se resolve sozinha. Depois, só quem ligou refaz o caminho, para os dois não se cruzarem.
                    delay(SHORT_LOSS)
                    while (true) {
                        if (call.outgoing) attempt { peer?.offer(restart = true)?.let { send(CallStep.Offer, sdp = it) } }
                        delay(RETRY)
                    }
                }
                timer = null
                finish(CallOutcome.Answered, tell = "hangup")
            }
        }
    }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: CallException) {
            // A tentativa seguinte ou o limite de tempo resolvem.
        }
    }

    private fun send(step: CallStep, sdp: String = "", reason: String = "", video: Boolean = false) {
        val call = _state.value ?: return
        repository?.sendCallSignal(call.contact.id, step, CallNote(call.id, sdp, reason, video))
    }

    private fun finish(outcome: CallOutcome, tell: String?) {
        val call = _state.value?.takeIf { it.live } ?: return
        if (tell != null) send(CallStep.End, reason = tell)
        val duration = call.activeSince?.let { clock() - it } ?: 0
        record(call.contact.id, call.id, call.outgoing, outcome, duration, call.startedAt, call.serverId, call.video)
        reset()
        _state.value = call.copy(phase = Phase.Ended, outcome = outcome, camera = false, theirCamera = false)
        // A tela mostra por um instante como acabou, e o aviso ao outro lado tem tempo de sair.
        timer = scope.launch {
            delay(GOODBYE)
            _state.update { if (it?.id == call.id) null else it }
        }
    }

    private fun record(chatId: String, id: String, outgoing: Boolean, outcome: CallOutcome, duration: Long, at: Long, serverId: Long, video: Boolean) {
        // Só uma perdida conta como não lida.
        val place = if (!outgoing && outcome == CallOutcome.Missed) serverId else 0
        repository?.recordCall(chatId, id, outgoing, CallRecord(outcome, duration, video), at, place)
    }

    private fun expire(after: Long, action: () -> Unit) {
        timer?.cancel()
        timer = scope.launch {
            delay(after)
            timer = null // [finish] não pode cancelar a si mesmo
            action()
        }
    }

    private fun reset() {
        timer?.cancel()
        timer = null
        setup?.cancel()
        setup = null
        offer = null
        peer?.close()
        peer = null
    }

    /** A conta mudou ou saiu. */
    private fun abandon() {
        reset()
        _state.value = null
    }

    companion object {
        const val NO_ANSWER = 45_000L
        const val CONNECT = 30_000L
        const val SHORT_LOSS = 2_000L
        const val RETRY = 7_000L
        const val RECOVERY = 40_000L
        const val GOODBYE = 2_000L
    }
}

/** Em que pé está, em um texto pronto para mostrar. */
fun CallState.status() = when (phase) {
    Phase.Calling -> "Chamando…"
    Phase.Incoming -> if (video) "Chamada de vídeo" else "Chamada de voz"
    Phase.Connecting -> "Conectando…"
    Phase.Active -> "Em chamada"
    Phase.Reconnecting -> "Reconectando…"
    Phase.Ended -> when (outcome) {
        CallOutcome.Missed -> if (outgoing) "Sem resposta" else "Chamada perdida"
        CallOutcome.Declined -> "Chamada recusada"
        CallOutcome.Busy -> "Ocupado em outra chamada"
        CallOutcome.Failed -> "Não foi possível conectar"
        else -> "Chamada encerrada"
    }
}
