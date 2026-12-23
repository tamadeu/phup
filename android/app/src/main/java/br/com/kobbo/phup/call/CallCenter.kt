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
    val outcome: CallOutcome? = null,
    /** Lugar do convite na fila do servidor. */
    val serverId: Long = 0,
) {
    val live get() = phase != Phase.Ended
}

/** A conexão de áudio com o outro aparelho. */
interface CallPeer {
    /** Com [restart], procura outro caminho para uma conexão que já existe. */
    suspend fun offer(restart: Boolean): String
    suspend fun answer(offer: String): String
    suspend fun accept(answer: String)
    fun mute(muted: Boolean)
    fun close()
}

/** O aparelho não conseguiu montar o áudio. */
class CallException(message: String) : Exception(message)

/**
 * A chamada em andamento, uma por vez. O [scope] precisa rodar uma coisa por vez.
 *
 * Os dois aparelhos se combinam por mensagens cifradas de ponta a ponta. Como a impressão digital
 * das chaves do áudio vai dentro delas, ninguém no caminho consegue se passar pelo outro lado.
 */
class CallCenter(
    private val scope: CoroutineScope,
    accounts: Flow<ChatRepository?>,
    private val newPeer: (relay: RelayDto, onConnected: (Boolean) -> Unit) -> CallPeer,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<CallState?>(null)
    val state = _state.asStateFlow()

    private var repository: ChatRepository? = null
    private var peer: CallPeer? = null
    private var offer: String? = null
    private var timer: Job? = null
    private var setup: Job? = null

    init {
        scope.launch {
            accounts.collectLatest { account ->
                abandon()
                repository = account
                account?.callSignals?.collect(::onSignal)
            }
        }
    }

    fun call(chatId: String) = scope.launch {
        if (_state.value?.live == true) return@launch
        val contact = repository?.chats?.value?.find { it.contact.id == chatId }?.contact ?: return@launch
        if (contact.isGroup || contact.isSelf) return@launch
        reset()
        val id = UUID.randomUUID().toString()
        _state.value = CallState(id, contact, outgoing = true, Phase.Calling, clock())
        expire(NO_ANSWER) { finish(CallOutcome.Missed, tell = "missed") }
        connect(id) {
            it.offer(restart = false).also { sdp -> send(CallStep.Offer, sdp = sdp) }
        }
    }

    fun answer() = scope.launch {
        val call = _state.value?.takeIf { it.phase == Phase.Incoming } ?: return@launch
        val offer = offer ?: return@launch
        _state.value = call.copy(phase = Phase.Connecting)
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

    private fun connect(id: String, talk: suspend (CallPeer) -> Unit) {
        setup = scope.launch {
            try {
                val relay = repository!!.relay()
                val new = newPeer(relay) { connected -> scope.launch { onConnected(id, connected) } }
                peer = new
                new.mute(_state.value?.muted == true)
                talk(new)
            } catch (_: IOException) {
                finish(CallOutcome.Failed, tell = "failed")
            } catch (_: CallException) {
                finish(CallOutcome.Failed, tell = "failed")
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
                        ring(signal)
                        answer()
                    }
                }
                else -> {
                    repository?.sendCallSignal(signal.chatId, CallStep.End, CallNote(signal.note.id, reason = "busy"))
                    record(signal.chatId, signal.note.id, outgoing = false, CallOutcome.Missed, 0, clock(), signal.serverId)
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

    private fun ring(signal: CallSignal) {
        val contact = repository?.chats?.value?.find { it.contact.id == signal.chatId }?.contact ?: return
        reset()
        offer = signal.note.sdp
        _state.value = CallState(signal.note.id, contact, outgoing = false, Phase.Incoming, clock(), serverId = signal.serverId)
        // Quem ligou desiste antes; isto só vale se o aviso dele se perder.
        expire(NO_ANSWER + 10_000) { finish(CallOutcome.Missed, tell = null) }
    }

    /** O outro lado mudou de rede e procura um caminho novo. */
    private suspend fun renew(sdp: String) = attempt {
        val answer = peer?.answer(sdp) ?: return@attempt
        send(CallStep.Answer, sdp = answer)
    }

    private fun onConnected(id: String, connected: Boolean) {
        val call = _state.value?.takeIf { it.live && it.id == id } ?: return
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

    private fun send(step: CallStep, sdp: String = "", reason: String = "") {
        val call = _state.value ?: return
        repository?.sendCallSignal(call.contact.id, step, CallNote(call.id, sdp, reason))
    }

    private fun finish(outcome: CallOutcome, tell: String?) {
        val call = _state.value?.takeIf { it.live } ?: return
        if (tell != null) send(CallStep.End, reason = tell)
        val duration = call.activeSince?.let { clock() - it } ?: 0
        record(call.contact.id, call.id, call.outgoing, outcome, duration, call.startedAt, call.serverId)
        reset()
        _state.value = call.copy(phase = Phase.Ended, outcome = outcome)
        // A tela mostra por um instante como acabou, e o aviso ao outro lado tem tempo de sair.
        timer = scope.launch {
            delay(GOODBYE)
            _state.update { if (it?.id == call.id) null else it }
        }
    }

    private fun record(chatId: String, id: String, outgoing: Boolean, outcome: CallOutcome, duration: Long, at: Long, serverId: Long) {
        // Só uma perdida conta como não lida.
        val place = if (!outgoing && outcome == CallOutcome.Missed) serverId else 0
        repository?.recordCall(chatId, id, outgoing, CallRecord(outcome, duration), at, place)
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
    Phase.Incoming -> "Chamada de voz"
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
