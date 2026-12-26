package br.com.kobbo.phup.call

import br.com.kobbo.phup.data.CallNote
import br.com.kobbo.phup.data.CallOutcome
import br.com.kobbo.phup.data.CallRecord
import br.com.kobbo.phup.data.CallSignal
import br.com.kobbo.phup.data.CallStep
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.RelayDto
import br.com.kobbo.phup.data.RoomNote
import br.com.kobbo.phup.data.RoomSignal
import br.com.kobbo.phup.data.RoomStep
import br.com.kobbo.phup.data.nowMillis
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException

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
    /** Quem mais está na chamada. Só em grupos. */
    val people: List<CallPerson> = emptyList(),
    /** Nome de quem chamou o grupo. */
    val caller: String? = null,
    /** A câmera desligou porque entrou gente demais para o vídeo. */
    val crowded: Boolean = false,
) {
    val live get() = phase != Phase.Ended
    val group get() = contact.isGroup

    /** Com mais gente, a chamada segue só com voz. */
    val fitsVideo get() = people.size + 1 <= MAX_WITH_VIDEO
}

/** A conexão de som e imagem com o aparelho de outra pessoa. */
interface CallLink {
    /** Com [restart], procura outro caminho para uma conexão que já existe. */
    suspend fun offer(restart: Boolean): String
    suspend fun answer(offer: String): String
    suspend fun accept(answer: String)

    /** Conta ao outro lado, pela própria conexão, se a câmera está ligada. */
    fun tellCamera()
    fun close()
}

/** Uma chamada a dois: a conexão, com o microfone e a câmera deste aparelho. */
interface CallPeer : CallLink {
    fun mute(muted: Boolean)
    fun camera(on: Boolean)
    fun flipCamera()
}

/** O que acontece na conexão. Pode chegar de qualquer thread. */
interface LinkEvents {
    fun connected(on: Boolean)

    /** O caminho para [CallLink.tellCamera] abriu. */
    fun ready()
    fun theirCamera(on: Boolean)
}

/** O que acontece com a câmera deste aparelho. */
interface CameraEvents {
    fun flipped(front: Boolean)
    fun cameraFailed()
}

interface PeerEvents : LinkEvents, CameraEvents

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
    private val newRoom: (relay: RelayDto, events: CameraEvents) -> CallRoom,
    /** Se há um fone ligado, o vídeo não passa o som para o viva-voz. */
    private val headset: () -> Boolean = { false },
    private val clock: () -> Long = ::nowMillis,
) {
    private val _state = MutableStateFlow<CallState?>(null)
    val state = _state.asStateFlow()

    private var repository: ChatRepository? = null
    private var peer: CallPeer? = null
    private var room: RoomCall? = null
    private val watch = RoomWatch(scope, clock)

    /** As chamadas em andamento nos grupos, pelo id da conversa. */
    val ongoing = watch.calls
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
                if (account != null) {
                    coroutineScope {
                        launch { account.roomSignals.collect(::onRoomSignal) }
                        launch { account.chats.collect { keepMembers() } }
                        launch { remindGroup() }
                        account.callSignals.collect(::onSignal)
                    }
                }
            }
        }
    }

    /** Em um grupo que já tem uma chamada, entra nela. [camera] é falso em uma chamada de vídeo de quem não liberou a câmera. */
    fun call(chatId: String, video: Boolean = false, camera: Boolean = video) = scope.launch {
        if (_state.value?.live == true) return@launch
        val contact = repository?.chats?.value?.find { it.contact.id == chatId }?.contact ?: return@launch
        if (contact.isSelf) return@launch
        if (contact.isGroup) {
            if (myId(chatId) == null) return@launch
            val current = watch.calls.value[chatId]
            if (current != null) join(contact, current, camera) else gather(contact, video, camera)
            return@launch
        }
        reset()
        val id = newId()
        _state.value = CallState(id, contact, outgoing = true, Phase.Calling, clock(), speaker = video && !headset(), video = video, camera = camera)
        expire(NO_ANSWER) { finish(CallOutcome.Missed, tell = "missed") }
        connect(id) {
            it.offer(restart = false).also { sdp -> send(CallStep.Offer, sdp = sdp, video = video) }
        }
    }

    fun answer(camera: Boolean = false) = scope.launch {
        val call = _state.value?.takeIf { it.phase == Phase.Incoming } ?: return@launch
        if (call.group) {
            val current = watch.calls.value[call.contact.id]
            if (current == null) finish(CallOutcome.Missed, tell = null) else join(call.contact, current, camera, call)
            return@launch
        }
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
        scope.launch {
            peer?.mute(muted)
            room?.mute(muted)
        }
        _state.update { it?.copy(muted = muted) }
    }

    fun speaker(on: Boolean) = _state.update { it?.copy(speaker = on) }

    fun camera(on: Boolean) = scope.launch {
        val call = _state.value?.takeIf { it.live && it.phase != Phase.Incoming } ?: return@launch
        if (on == call.camera || (on && call.group && !call.fitsVideo)) return@launch
        // Quem liga a câmera está olhando para a tela. Se quem ligou foi o outro lado, o som fica como estava:
        // o celular pode estar na orelha.
        _state.update { it?.copy(camera = on, video = it.video || on, cameraFailed = false, speaker = it.speaker || (on && !headset()), crowded = false) }
        film()
        // Quem está fora da chamada fica sabendo que agora ela é de vídeo.
        if (on && !call.video) room?.announce(video = true)
    }

    fun flipCamera() = scope.launch {
        peer?.flipCamera()
        room?.flipCamera()
    }

    /** Fora da tela, a câmera para. */
    fun onScreen(screen: Any, shown: Boolean) = scope.launch {
        if (shown) screens += screen else screens -= screen
        film()
    }

    private fun film() {
        val on = onScreen && _state.value?.let { it.live && it.camera } == true
        peer?.camera(on)
        room?.camera(on)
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

    private open inner class Camera(private val id: String) : CameraEvents {
        protected fun during(action: (CallState) -> Unit) {
            scope.launch { _state.value?.takeIf { it.live && it.id == id }?.let(action) }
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

    private fun events(id: String) = object : Camera(id), PeerEvents {
        override fun connected(on: Boolean) = during { onConnected(it, on) }
        override fun ready() = during { peer?.tellCamera() }
        override fun theirCamera(on: Boolean) = during {
            _state.update { it?.copy(theirCamera = on, canVideo = true, video = it.video || on) }
        }
    }

    // Grupos

    private fun myId(chatId: String) = groupOf(chatId)?.takeIf { !it.left }?.members?.find { it.isMe }?.id

    private fun groupOf(chatId: String) = repository?.chats?.value?.find { it.contact.id == chatId }?.group

    /** Chama o grupo inteiro. */
    private fun gather(contact: Contact, video: Boolean, camera: Boolean) {
        reset()
        val id = newId()
        _state.value = CallState(
            id, contact, outgoing = true, Phase.Calling, clock(),
            speaker = video && !headset(), video = video, camera = camera, canVideo = true,
        )
        expire(NO_ANSWER) { finish(CallOutcome.Missed, tell = "missed") }
        enter(id, contact.id, RoomNote(id, RoomStep.Ring.name, video = video))
    }

    /** Entra em uma chamada que já existe. [from] é o que já aparecia na tela. */
    private fun join(contact: Contact, current: OngoingCall, camera: Boolean, from: CallState? = null) {
        reset()
        val call = CallState(
            current.id, contact, outgoing = false, Phase.Connecting, from?.startedAt ?: clock(),
            muted = from?.muted == true, speaker = (current.video || camera) && !headset(),
            video = current.video || camera, camera = camera, canVideo = true, serverId = from?.serverId ?: 0,
        )
        _state.value = call
        if (current.full) {
            _state.value = call.copy(phase = Phase.Ended, camera = false, outcome = CallOutcome.Busy)
            goodbye(call.id)
            return
        }
        expire(CONNECT) { finish(CallOutcome.Failed, tell = "failed") }
        enter(current.id, contact.id, RoomNote(current.id, RoomStep.Join.name, video = camera))
    }

    private fun enter(id: String, chatId: String, hello: RoomNote) {
        setup = scope.launch {
            try {
                val account = repository!!
                val media = newRoom(account.relay(), Camera(id))
                val new = RoomCall(
                    scope, id, myId(chatId).orEmpty(), media,
                    send = { account.sendRoomNote(chatId, it) },
                    onChange = ::onRoom,
                    onLost = { watch.lost(chatId, id, it) },
                )
                room = new
                new.mute(_state.value?.muted == true)
                film()
                account.sendRoomNote(chatId, hello)
            } catch (_: IOException) {
                finish(CallOutcome.Failed, tell = "failed")
            } catch (_: CallException) {
                finish(CallOutcome.Failed, tell = "failed")
            }
        }
    }

    private fun onRoomSignal(signal: RoomSignal) {
        val me = myId(signal.chatId) ?: return
        val note = signal.note
        watch.follow(signal, me)
        val call = _state.value?.takeIf { it.live }
        if (call != null && call.contact.id == signal.chatId) {
            if (call.phase == Phase.Incoming) return follow(call, me)
            if (call.id == note.id) {
                room?.onSignal(signal)
                return
            }
            // Duas chamadas no mesmo grupo: a que já tem gente fica; no empate, a de menor id, em todos os aparelhos.
            val alone = call.phase == Phase.Calling && call.people.isEmpty()
            val current = watch.calls.value[signal.chatId]
            if (alone && current != null && current.id == note.id && (current.people.size > 1 || note.id < call.id)) {
                leaveRoom()
                join(call.contact, current.copy(video = current.video || call.video), call.camera, call)
            } else if (!alone && note.action == RoomStep.Ring) {
                room?.remind(call.video)
            }
            return
        }
        if (note.action != RoomStep.Ring) return
        if (signal.late || call != null) {
            record(signal.chatId, note.id, outgoing = false, CallOutcome.Missed, 0, signal.sentAt, signal.serverId, note.video)
            return
        }
        val chat = repository?.chats?.value?.find { it.contact.id == signal.chatId } ?: return
        reset()
        _state.value = CallState(
            note.id, chat.contact, outgoing = false, Phase.Incoming, clock(), serverId = signal.serverId, video = note.video,
            caller = chat.group?.members?.find { it.id == signal.from }?.name, canVideo = true,
        )
        expire(NO_ANSWER) { finish(CallOutcome.Missed, tell = null) }
    }

    /** Enquanto toca, a chamada pode acabar ou dar lugar a outra que começou junto. */
    private fun follow(call: CallState, me: String) {
        val current = watch.calls.value[call.contact.id]
        if (current == null || (current.people - me).isEmpty()) {
            finish(CallOutcome.Missed, tell = null)
        } else if (current.id != call.id || current.video != call.video) {
            _state.value = call.copy(id = current.id, video = current.video)
        }
    }

    private fun onRoom() {
        val room = room ?: return
        val call = _state.value?.takeIf { it.live } ?: return
        val members = groupOf(call.contact.id)?.members.orEmpty().associateBy { it.id }
        val connected = room.connected
        val filming = room.filming
        val people = room.people.map { CallPerson(it, members[it]?.name ?: "Alguém", members[it]?.photo, it in connected, it in filming) }
        val crowded = call.camera && people.size + 1 > MAX_WITH_VIDEO
        val next = call.copy(
            people = people, theirCamera = filming.isNotEmpty(), video = call.video || filming.isNotEmpty(),
            camera = call.camera && !crowded, crowded = call.crowded || crowded,
        )
        _state.value = next
        when {
            connected.isNotEmpty() -> if (call.phase != Phase.Active) {
                timer?.cancel()
                _state.value = next.copy(phase = Phase.Active, activeSince = call.activeSince ?: clock())
            }
            people.isEmpty() -> when {
                call.activeSince != null -> finish(CallOutcome.Answered, tell = "hangup")
                // Quem entrou desistiu: o resto do grupo ainda pode atender.
                call.outgoing -> if (call.phase != Phase.Calling) {
                    _state.value = next.copy(phase = Phase.Calling)
                    expire(NO_ANSWER) { finish(CallOutcome.Missed, tell = "missed") }
                }
                else -> finish(CallOutcome.Failed, tell = "failed")
            }
            // Cada conexão tem o próprio prazo, e quem não volta sai de [people].
            call.phase == Phase.Active -> _state.value = next.copy(phase = Phase.Reconnecting)
            call.phase == Phase.Calling -> {
                timer?.cancel()
                _state.value = next.copy(phase = Phase.Connecting)
            }
        }
        if (crowded) film()
    }

    private fun keepMembers() {
        val call = _state.value?.takeIf { it.live && it.group } ?: return
        val group = groupOf(call.contact.id)
        if (group == null || group.left) {
            finish(if (call.activeSince != null) CallOutcome.Answered else CallOutcome.Missed, tell = "hangup")
        } else {
            room?.keepOnly(group.members.map { it.id }.toSet())
        }
    }

    private suspend fun remindGroup() {
        while (true) {
            delay(RoomWatch.REMIND)
            val call = _state.value?.takeIf { it.live && it.activeSince != null }
            if (call != null) room?.remind(call.camera || call.theirCamera)
        }
    }

    private fun leaveRoom() {
        val call = _state.value ?: return
        if (room != null) repository?.sendRoomNote(call.contact.id, RoomNote(call.id, RoomStep.Leave.name))
    }

    // A dois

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
        if (call.group) leaveRoom() else if (tell != null) send(CallStep.End, reason = tell)
        val duration = call.activeSince?.let { clock() - it } ?: 0
        record(call.contact.id, call.id, call.outgoing, outcome, duration, call.startedAt, call.serverId, call.video)
        reset()
        _state.value = call.copy(phase = Phase.Ended, outcome = outcome, camera = false, theirCamera = false, people = emptyList())
        goodbye(call.id)
    }

    /** A tela mostra por um instante como acabou, e o aviso ao outro lado tem tempo de sair. */
    private fun goodbye(id: String) {
        timer = scope.launch {
            delay(GOODBYE)
            _state.update { if (it?.id == id) null else it }
        }
    }

    private fun record(chatId: String, id: String, outgoing: Boolean, outcome: CallOutcome, duration: Long, at: Long, serverId: Long, video: Boolean) {
        // Só uma perdida conta como não lida.
        val place = if (!outgoing && outcome == CallOutcome.Missed) serverId else 0
        repository?.recordCall(chatId, id, outgoing, CallRecord(outcome, duration, video), at, place)
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun newId() = Uuid.random().toString()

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
        val left = room
        room = null // o que mudar enquanto fecha não importa mais
        left?.close()
    }

    /** A conta mudou ou saiu. */
    private fun abandon() {
        reset()
        watch.clear()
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
    Phase.Incoming -> (if (video) "Chamada de vídeo" else "Chamada de voz") + caller?.let { " de $it" }.orEmpty()
    Phase.Connecting -> "Conectando…"
    Phase.Active -> "Em chamada"
    Phase.Reconnecting -> "Reconectando…"
    Phase.Ended -> when (outcome) {
        CallOutcome.Missed -> if (outgoing) "Sem resposta" else "Chamada perdida"
        CallOutcome.Declined -> "Chamada recusada"
        CallOutcome.Busy -> if (group) "A chamada já está cheia" else "Ocupado em outra chamada"
        CallOutcome.Failed -> "Não foi possível conectar"
        else -> "Chamada encerrada"
    }
}
