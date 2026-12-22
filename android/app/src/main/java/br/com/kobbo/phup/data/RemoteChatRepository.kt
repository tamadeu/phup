package br.com.kobbo.phup.data

import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data class PendingMessage(val clientId: String, val text: String, val createdAt: Long, val failed: Boolean = false)

/** Uma conversa como fica guardada no aparelho. */
@Serializable
data class StoredChat(
    val id: String,
    val peer: UserDto,
    val messages: List<MessageDto> = emptyList(),
    val pending: List<PendingMessage> = emptyList(),
    val unread: Int = 0,
    val readId: Long = 0,
    val peerDeliveredId: Long = 0,
    val peerReadId: Long = 0,
    /**
     * Tudo até este id já está no aparelho. Uma resposta de envio não o avança:
     * ela pode chegar antes de mensagens que a outra pessoa mandou enquanto estávamos fora do ar.
     */
    val syncedId: Long = 0,
    val hasOlder: Boolean = false,
) {
    val lastId get() = messages.lastOrNull()?.id ?: 0

    fun plus(new: List<MessageDto>): StoredChat {
        if (new.isEmpty()) return this
        val sent = new.mapTo(HashSet()) { it.clientId }
        return copy(
            messages = (messages + new).distinctBy { it.id }.sortedBy { it.id },
            pending = pending.filterNot { it.clientId in sent },
        )
    }
}

class RemoteChatRepository(
    private val api: ChatApi,
    private val user: UserDto,
    private val file: File,
    private val foreground: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val onUnauthorized: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : ChatRepository {

    override val demo = false
    override val me = Profile(user.name.orEmpty(), user.username)
    override val calls = emptyList<Call>()
    override val moments = emptyList<Moment>()

    private val stored = MutableStateFlow(load())
    override val chats: StateFlow<List<Chat>> = stored
        .map(::toChats)
        .stateIn(scope, SharingStarted.Eagerly, toChats(stored.value))

    private val _typing = MutableStateFlow(emptySet<String>())
    override val typing = _typing.asStateFlow()
    private val typingTimeouts = HashMap<String, Job>()
    private var lastTypingSent = 0L

    private val outbox = Channel<Unit>(Channel.CONFLATED)
    private val loadingOlder = MutableStateFlow(emptySet<String>())

    init {
        scope.launch { stored.collect(::save) }
        scope.launch { foreground.collectLatest { if (it) stayConnected() } }
        scope.launch {
            outbox.trySend(Unit)
            for (signal in outbox) {
                while (true) {
                    foreground.first { it }
                    if (flush()) break
                    delay(5_000)
                }
            }
        }
    }

    override fun send(chatId: String, text: String) {
        val body = text.trim()
        if (body.isEmpty()) return
        update(chatId) { it.copy(pending = it.pending + PendingMessage(UUID.randomUUID().toString(), body, clock())) }
        outbox.trySend(Unit)
    }

    override fun markRead(chatId: String) {
        val chat = find(chatId) ?: return
        if (chat.unread == 0 && chat.readId >= chat.lastId) return
        update(chatId) { it.copy(unread = 0, readId = maxOf(it.readId, chat.lastId)) }
        scope.launch { attempt { api.receipt(chatId, chat.lastId, read = true) } }
    }

    override fun onTyping(chatId: String) {
        val now = clock()
        if (now - lastTypingSent < 3_000) return
        lastTypingSent = now
        api.sendTyping(chatId)
    }

    override fun loadOlder(chatId: String) {
        val chat = find(chatId) ?: return
        val first = chat.messages.firstOrNull() ?: return
        if (!chat.hasOlder || chatId in loadingOlder.value) return
        loadingOlder.update { it + chatId }
        scope.launch {
            attempt {
                val page = api.messages(chatId, before = first.id)
                update(chatId) { it.plus(page).copy(hasOlder = page.size == PAGE_SIZE) }
            }
            loadingOlder.update { it - chatId }
        }
    }

    override suspend fun startChat(username: String): String {
        val chat = api.createChat(username)
        stored.update { all -> if (all.any { it.id == chat.id }) all else all + chat.toStored() }
        return chat.id
    }

    private suspend fun stayConnected() {
        var wait = 1_000L
        while (true) {
            attempt {
                api.listen(
                    onOpen = {
                        sync()
                        wait = 1_000L
                        outbox.trySend(Unit)
                    },
                    onEvent = ::onEvent,
                )
            }
            delay(wait)
            wait = (wait * 2).coerceAtMost(30_000L)
        }
    }

    /** Busca o que mudou enquanto o app esteve desconectado. */
    private suspend fun sync() {
        for (remote in api.chats()) {
            val local = find(remote.id)
            val fresh = mutableListOf<MessageDto>()
            var hasOlder = local?.hasOlder ?: false
            val lastRemote = remote.lastMessage?.id ?: 0
            if (local == null || local.syncedId == 0L) {
                if (lastRemote > 0) {
                    fresh += api.messages(remote.id)
                    hasOlder = fresh.size == PAGE_SIZE
                }
            } else {
                var from = local.syncedId
                while (from < lastRemote) {
                    val page = api.messages(remote.id, after = from)
                    fresh += page
                    if (page.size < PAGE_SIZE) break
                    from = page.last().id
                }
            }

            stored.update { all -> if (all.any { it.id == remote.id }) all else all + remote.toStored() }
            update(remote.id) { chat ->
                chat.plus(fresh).copy(
                    peer = remote.peer,
                    // Lida aqui, mas o aviso não chegou ao servidor.
                    unread = if (chat.readId >= lastRemote) 0 else remote.unread,
                    readId = maxOf(chat.readId, remote.readId),
                    peerDeliveredId = maxOf(chat.peerDeliveredId, remote.peerDeliveredId),
                    peerReadId = maxOf(chat.peerReadId, remote.peerReadId),
                    syncedId = maxOf(chat.syncedId, fresh.lastOrNull()?.id ?: 0),
                    hasOlder = hasOlder,
                )
            }
            val readHere = local?.readId ?: 0
            if (readHere > remote.readId) {
                api.receipt(remote.id, readHere, read = true)
            }
            fresh.lastOrNull { it.senderId != user.id }?.let { api.receipt(remote.id, it.id, read = false) }
        }
    }

    private suspend fun onEvent(event: EventDto) {
        when (event) {
            is EventDto.Message -> {
                val message = event.message
                val chat = find(message.chatId)
                if (chat == null) {
                    sync() // alguém abriu uma conversa nova
                    return
                }
                val theirs = message.senderId != user.id
                val isNew = theirs && chat.messages.none { it.id == message.id }
                update(chat.id) {
                    it.plus(listOf(message)).copy(
                        unread = if (isNew) it.unread + 1 else it.unread,
                        syncedId = maxOf(it.syncedId, message.id),
                    )
                }
                if (theirs) {
                    stopTyping(chat.id)
                    scope.launch { attempt { api.receipt(chat.id, message.id, read = false) } }
                }
            }
            is EventDto.Receipt -> update(event.chatId) {
                if (event.userId == user.id) {
                    val readId = maxOf(it.readId, event.readId)
                    it.copy(readId = readId, unread = if (readId >= it.lastId) 0 else it.unread)
                } else {
                    it.copy(
                        peerDeliveredId = maxOf(it.peerDeliveredId, event.deliveredId),
                        peerReadId = maxOf(it.peerReadId, event.readId),
                    )
                }
            }
            is EventDto.Typing -> {
                typingTimeouts.remove(event.chatId)?.cancel()
                _typing.update { it + event.chatId }
                typingTimeouts[event.chatId] = scope.launch {
                    delay(5_000)
                    _typing.update { it - event.chatId }
                }
            }
        }
    }

    private fun stopTyping(chatId: String) {
        typingTimeouts.remove(chatId)?.cancel()
        _typing.update { it - chatId }
    }

    /** Envia a fila em ordem. Devolve `false` se precisa tentar de novo. */
    private suspend fun flush(): Boolean {
        for (chat in stored.value) {
            for (message in chat.pending) {
                if (message.failed) continue
                try {
                    val sent = api.send(chat.id, message.clientId, message.text)
                    update(chat.id) { it.plus(listOf(sent)) }
                } catch (e: ApiException) {
                    if (e.status == 401) {
                        onUnauthorized()
                        return true
                    }
                    if (e.status !in 400..499 || e.status == 408 || e.status == 429) return false
                    // O servidor recusou: insistir não adianta.
                    update(chat.id) { c ->
                        c.copy(pending = c.pending.map { if (it.clientId == message.clientId) it.copy(failed = true) else it })
                    }
                } catch (_: IOException) {
                    return false
                }
            }
        }
        return true
    }

    /** Falhas de rede se resolvem na próxima sincronização; só a sessão encerrada pede ação. */
    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: ApiException) {
            if (e.status == 401) onUnauthorized()
        } catch (_: IOException) {
        }
    }

    private fun find(chatId: String) = stored.value.find { it.id == chatId }

    private fun update(chatId: String, change: (StoredChat) -> StoredChat) =
        stored.update { all -> all.map { if (it.id == chatId) change(it) else it } }

    private fun ChatDto.toStored() = StoredChat(id, peer, readId = readId)

    // Guardar no aparelho

    private fun load(): List<StoredChat> =
        runCatching { ApiJson.decodeFromString<List<StoredChat>>(file.readText()) }.getOrDefault(emptyList())

    private fun save(chats: List<StoredChat>) {
        runCatching {
            // Escreve ao lado e troca, para uma queda no meio não estragar o arquivo.
            val temporary = File(file.path + ".tmp")
            temporary.writeText(ApiJson.encodeToString(chats))
            temporary.renameTo(file)
        }
    }

    // Mostrar na tela

    private fun toChats(all: List<StoredChat>): List<Chat> = all
        .sortedByDescending { it.pending.lastOrNull()?.createdAt ?: it.messages.lastOrNull()?.sentAt ?: Long.MAX_VALUE }
        .map { chat ->
            val name = chat.peer.name ?: chat.peer.username.orEmpty()
            val sent = chat.messages.map { message ->
                Message(
                    id = message.clientId,
                    content = Content.Text(message.text),
                    time = time(message.sentAt),
                    mine = message.senderId == user.id,
                    delivery = when {
                        message.id <= chat.peerReadId -> Delivery.Read
                        message.id <= chat.peerDeliveredId -> Delivery.Delivered
                        else -> Delivery.Sent
                    },
                    day = day(message.sentAt),
                )
            }
            val pending = chat.pending.map {
                Message(
                    id = it.clientId,
                    content = Content.Text(it.text),
                    time = time(it.createdAt),
                    mine = true,
                    delivery = if (it.failed) Delivery.Failed else Delivery.Pending,
                    day = day(it.createdAt),
                )
            }
            val last = chat.pending.lastOrNull()?.createdAt ?: chat.messages.lastOrNull()?.sentAt
            Chat(
                contact = Contact(chat.id, name, avatar = null, username = chat.peer.username),
                messages = sent + pending,
                listTime = last?.let { if (day(it) == "Hoje") time(it) else day(it) }.orEmpty(),
                unread = chat.unread,
            )
        }

    private fun time(millis: Long) = at(millis).format(HOUR)

    private fun day(millis: Long): String {
        val today = at(clock()).toLocalDate()
        val date: LocalDate = at(millis).toLocalDate()
        return when {
            !date.isBefore(today) -> "Hoje"
            date == today.minusDays(1) -> "Ontem"
            date.isAfter(today.minusDays(7)) ->
                date.dayOfWeek.getDisplayName(TextStyle.SHORT, BRAZIL).replaceFirstChar { it.uppercase() }
            else -> date.format(DATE)
        }
    }

    private fun at(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())

    private companion object {
        val BRAZIL: Locale = Locale.forLanguageTag("pt-BR")
        val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yy")
    }
}
