package br.com.kobbo.phup.call

import br.com.kobbo.phup.data.RoomNote
import br.com.kobbo.phup.data.RoomSignal
import br.com.kobbo.phup.data.RoomStep
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Cada aparelho manda uma cópia do som e da imagem para cada pessoa, e é isso que limita o tamanho. */
const val MAX_IN_CALL = 8
const val MAX_WITH_VIDEO = 4

/** Outra pessoa de uma chamada em grupo. */
data class CallPerson(
    val id: String,
    val name: String,
    val photo: String? = null,
    val connected: Boolean = false,
    val camera: Boolean = false,
)

/** O microfone e a câmera deste aparelho, com uma conexão para cada pessoa. */
interface CallRoom {
    /** A conexão nova com [person] substitui a anterior, que já foi fechada. */
    fun link(person: String, events: LinkEvents): CallLink

    /** Divide o vídeo que sai entre [people] pessoas. */
    fun share(people: Int)
    fun mute(muted: Boolean)
    fun camera(on: Boolean)
    fun flipCamera()

    /** Depois de fechar todas as conexões. */
    fun close()
}

/**
 * Uma chamada em grupo vista de dentro. Cada par de pessoas tem a própria conexão, e quem tem o menor
 * id é quem a propõe e a refaz, para os dois lados nunca se cruzarem.
 */
internal class RoomCall(
    private val scope: CoroutineScope,
    private val id: String,
    private val me: String,
    private val room: CallRoom,
    private val send: (RoomNote) -> Unit,
    /** Alguém entrou, saiu, conectou, caiu ou mexeu na câmera. */
    private val onChange: () -> Unit,
    /** A pessoa sumiu sem avisar. */
    private val onLost: (String) -> Unit,
) {
    private class Line(val id: String, val link: CallLink, val work: Job) {
        val turn = Mutex()

        fun close() {
            work.cancel() // antes de fechar: nada pode mexer em uma conexão fechada
            link.close()
        }
    }

    private class Guest(val person: String) {
        var line: Line? = null
        var connected = false
        var camera = false
        var timer: Job? = null
    }

    private val guests = LinkedHashMap<String, Guest>()

    val people get() = guests.keys.toList()
    val connected get() = guests.values.filter { it.connected }.map { it.person }.toSet()
    val filming get() = guests.values.filter { it.camera }.map { it.person }.toSet()

    fun onSignal(signal: RoomSignal) {
        val from = signal.from
        val note = signal.note
        if (note.to.isNotEmpty() && note.to != me) return
        when (note.action) {
            RoomStep.Join -> {
                drop(from) // entrou de novo: a conexão anterior não serve mais
                greet(from)
            }
            RoomStep.Here -> if (from !in guests) greet(from, answer = note.to.isEmpty())
            RoomStep.Offer -> if (from < me) {
                val guest = guests[from] ?: welcome(from)
                val line = guest.line?.takeIf { it.id == note.link } ?: open(guest, note.link)
                if (line != null) work(line) { say(RoomStep.Answer, from, line.id, line.link.answer(note.sdp)) }
            }
            RoomStep.Answer -> guests[from]?.line?.takeIf { it.id == note.link }?.let { line -> work(line) { line.link.accept(note.sdp) } }
            RoomStep.Leave -> remove(from)
            RoomStep.Ring, null -> Unit
        }
    }

    /** [answer] é falso quando a pessoa já sabe que estou aqui. */
    private fun greet(person: String, answer: Boolean = true) {
        val guest = welcome(person)
        when {
            me < person -> propose(guest)
            answer -> say(RoomStep.Here, person)
        }
    }

    private fun welcome(person: String): Guest {
        val guest = Guest(person)
        guests[person] = guest
        guest.timer = scope.launch {
            delay(CallCenter.CONNECT)
            lose(guest)
        }
        room.share(guests.size)
        onChange()
        return guest
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun propose(guest: Guest) {
        val line = open(guest, Uuid.random().toString()) ?: return
        work(line) { say(RoomStep.Offer, guest.person, line.id, line.link.offer(restart = false)) }
    }

    /** Nulo se o aparelho não conseguiu. O prazo de quem espera resolve. */
    private fun open(guest: Guest, lineId: String): Line? {
        guest.line?.close()
        guest.line = null
        guest.connected = false
        guest.camera = false
        val link = try {
            room.link(guest.person, events(guest, lineId))
        } catch (_: CallException) {
            return null
        }
        room.share(guests.size)
        return Line(lineId, link, Job(scope.coroutineContext[Job])).also { guest.line = it }
    }

    /** Uma coisa por vez em cada conexão, sem que uma pessoa espere pela outra. */
    private fun work(line: Line, action: suspend () -> Unit) {
        scope.launch(line.work) {
            line.turn.withLock {
                try {
                    action()
                } catch (_: CallException) {
                    // A tentativa seguinte ou o limite de tempo resolvem.
                }
            }
        }
    }

    private fun events(guest: Guest, lineId: String) = object : LinkEvents {
        private fun during(action: (Line) -> Unit) {
            scope.launch { guest.line?.takeIf { guests[guest.person] === guest && it.id == lineId }?.let(action) }
        }

        override fun connected(on: Boolean) = during { onConnected(guest, it, on) }
        override fun ready() = during { it.link.tellCamera() }
        override fun theirCamera(on: Boolean) = during {
            guest.camera = on
            onChange()
        }
    }

    private fun onConnected(guest: Guest, line: Line, on: Boolean) {
        if (on == guest.connected) return
        guest.connected = on
        guest.timer?.cancel()
        guest.timer = if (on) null else scope.launch {
            withTimeoutOrNull(CallCenter.RECOVERY) {
                delay(CallCenter.SHORT_LOSS)
                while (true) {
                    if (me < guest.person) work(line) { say(RoomStep.Offer, guest.person, line.id, line.link.offer(restart = true)) }
                    delay(CallCenter.RETRY)
                }
            }
            lose(guest)
        }
        onChange()
    }

    private fun lose(guest: Guest) {
        if (guests[guest.person] !== guest) return
        guest.timer = null // quem chama é ele mesmo
        onLost(guest.person)
        remove(guest.person)
    }

    /** Sem contar a ninguém que a pessoa saiu. */
    private fun drop(person: String): Boolean {
        val guest = guests.remove(person) ?: return false
        guest.timer?.cancel()
        guest.line?.close()
        return true
    }

    private fun remove(person: String) {
        if (!drop(person)) return
        room.share(guests.size)
        onChange()
    }

    /** Quem saiu do grupo sai da chamada, mesmo que o app da pessoa não colabore. */
    fun keepOnly(members: Set<String>) = guests.keys.filter { it !in members }.forEach(::remove)

    /** Só uma pessoa lembra o grupo de que a chamada segue. */
    fun remind(video: Boolean) {
        if (connected.all { me < it }) announce(video)
    }

    fun announce(video: Boolean) = send(RoomNote(id, RoomStep.Here.name, video = video, people = listOf(me) + connected))

    private fun say(step: RoomStep, to: String, link: String = "", sdp: String = "") = send(RoomNote(id, step.name, to, link, sdp))

    fun mute(muted: Boolean) = room.mute(muted)

    fun camera(on: Boolean) {
        room.camera(on)
        for (guest in guests.values) guest.line?.link?.tellCamera()
    }

    fun flipCamera() = room.flipCamera()

    fun close() {
        guests.keys.toList().forEach(::drop)
        room.close()
    }
}

/** Uma chamada em um grupo desta conta, da qual ela pode ou não participar. */
data class OngoingCall(
    val id: String,
    /** Ids das outras pessoas que estão nela. */
    val people: Set<String>,
    val video: Boolean,
    /** Última notícia. */
    val heardAt: Long,
) {
    val full get() = people.size + 1 > if (video) MAX_WITH_VIDEO else MAX_IN_CALL
}

/** As chamadas em andamento nos grupos, pelo que as pessoas contam. Só existe na memória. */
internal class RoomWatch(private val scope: CoroutineScope, private val clock: () -> Long) {
    private val _calls = MutableStateFlow(emptyMap<String, OngoingCall>())
    val calls = _calls.asStateFlow()
    private var sweep: Job? = null

    /** [me] nunca conta entre as outras pessoas. */
    fun follow(signal: RoomSignal, me: String) {
        val note = signal.note
        val step = note.action ?: return
        val known = _calls.value[signal.chatId]
        val next = when {
            step == RoomStep.Leave -> if (known?.id == note.id) known.copy(people = known.people - signal.from) else known
            known == null || known.id == note.id || note beats known -> {
                val before = known?.takeIf { it.id == note.id }
                val told = note.people.take(MAX_IN_CALL * 2).toSet()
                OngoingCall(
                    note.id,
                    (if (told.isEmpty()) before?.people.orEmpty() else told) + signal.from - me,
                    video = if (step == RoomStep.Here && note.to.isEmpty()) note.video else note.video || before?.video == true,
                    heardAt = signal.sentAt,
                )
            }
            else -> known
        }
        set(signal.chatId, next)
    }

    /**
     * Se duas pessoas começaram ao mesmo tempo, vale a que já tem gente ou, no empate, a de menor id.
     * Um convite novo passa na frente de uma chamada antiga, que se ainda existir volta a dar notícia.
     */
    private infix fun RoomNote.beats(other: OngoingCall) =
        if (other.people.size < 2) people.size > 1 || id < other.id else action == RoomStep.Ring || people.size > 1

    fun lost(chatId: String, id: String, person: String) {
        val known = _calls.value[chatId]?.takeIf { it.id == id } ?: return
        set(chatId, known.copy(people = known.people - person))
    }

    private fun set(chatId: String, call: OngoingCall?) {
        val alive = call?.takeIf { it.people.isNotEmpty() && it.heardAt + FORGET > clock() }
        _calls.update { if (alive == null) it - chatId else it + (chatId to alive) }
        sweep?.cancel()
        val next = _calls.value.values.minOfOrNull { it.heardAt } ?: return
        sweep = scope.launch {
            delay(next + FORGET - clock())
            _calls.update { all -> all.filterValues { it.heardAt + FORGET > clock() } }
            sweep = null
            _calls.value.entries.firstOrNull()?.let { set(it.key, it.value) }
        }
    }

    fun clear() {
        sweep?.cancel()
        _calls.value = emptyMap()
    }

    companion object {
        /** De quanto em quanto tempo alguém da chamada lembra o grupo dela. */
        const val REMIND = 2 * 60_000L

        /** Sem notícia por esse tempo, a chamada acabou. */
        const val FORGET = 5 * 60_000L
    }
}
