package br.com.kobbo.phup.data

import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Base64
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import uniffi.phup_crypto.CryptoException
import uniffi.phup_crypto.Device
import uniffi.phup_crypto.InternalException

/** O que vai dentro da criptografia. */
@Serializable
private class Body(val id: String, val text: String, val sentAt: Long, val file: BodyFile? = null)

@Serializable
private class BodyFile(
    val type: String,
    val id: String,
    val key: String,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val waveform: List<Int> = emptyList(),
)

/**
 * Conversas cifradas de ponta a ponta. O [scope] precisa rodar uma coisa por vez.
 *
 * Toda mudança passa por [commit], que grava mensagens e chaves juntas antes de seguir.
 */
class RemoteChatRepository(
    private val api: ChatApi,
    private val user: UserDto,
    deviceId: String,
    private val store: ChatStore,
    /** Pasta das fotos e áudios desta conta. */
    private val media: File,
    private val foreground: StateFlow<Boolean>,
    /** Endereço deste aparelho no Firebase, quando houver. */
    private val pushToken: StateFlow<String?>,
    private val scope: CoroutineScope,
    private val onUnauthorized: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : ChatRepository {

    override val demo = false
    override val me = Profile(user.name.orEmpty(), user.username)
    override val calls = emptyList<Call>()
    override val moments = emptyList<Moment>()

    private val device: Device
    private var keysUploadedAt: Long
    private val stored: MutableStateFlow<List<StoredChat>>

    init {
        val saved = store.load()
        if (saved.deviceId == deviceId) {
            device = Device.load(saved.crypto)
            keysUploadedAt = saved.keysUploadedAt
            stored = MutableStateFlow(saved.chats)
        } else {
            device = Device.create(user.id, deviceId)
            keysUploadedAt = 0
            val chats = saved.chats.map { chat ->
                chat.copy(
                    groups = emptyMap(),
                    candidate = null,
                    needsGroup = true,
                    broken = false,
                    messages = chat.messages.map { if (it.pending) it.with(payload = null) else it },
                )
            }
            store.startDevice(deviceId, chats, device.takeChanges())
            stored = MutableStateFlow(chats)
        }
    }

    override val chats: StateFlow<List<Chat>> = stored
        .map(::toChats)
        .stateIn(scope, SharingStarted.Eagerly, toChats(stored.value))

    private val _typing = MutableStateFlow(emptySet<String>())
    override val typing = _typing.asStateFlow()
    private val typingTimeouts = HashMap<String, Job>()
    private var lastTypingSent = 0L
    private var registeredPush: String? = null
    private val syncing = Mutex()
    private val outbox = Channel<Unit>(Channel.CONFLATED)
    private val downloads = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch { pushToken.collect { attempt { registerPush() } } }
        scope.launch { foreground.collectLatest { if (it) stayConnected() } }
        scope.launch { work(outbox, ::flush) }
        scope.launch { work(downloads, ::downloadAll) }
    }

    /** Repete [task] a cada [signal]. Se ela devolve `false`, tenta de novo com espera crescente. */
    private suspend fun work(signal: Channel<Unit>, task: suspend () -> Boolean) {
        var wait = FIRST_RETRY
        while (true) {
            foreground.first { it }
            val done = task()
            val signaled = if (done) {
                signal.receive()
                true
            } else {
                withTimeoutOrNull(wait) { signal.receive() } != null
            }
            wait = if (signaled) FIRST_RETRY else (wait * 2).coerceAtMost(LAST_RETRY)
        }
    }

    override fun send(chatId: String, text: String) {
        val body = text.trim()
        if (body.isEmpty()) return
        enqueue(chatId, StoredMessage(UUID.randomUUID().toString(), Kind.Text, mine = true, body, clock()))
    }

    private fun enqueue(chatId: String, message: StoredMessage) = scope.launch {
        commit(chatId) { it.copy(messages = it.messages + if (it.isSelf) message.with(serverId = 0) else message) }
        outbox.trySend(Unit)
    }

    override fun sendFile(chatId: String, draft: FileDraft, caption: String) {
        val message = StoredMessage(
            key = UUID.randomUUID().toString(),
            kind = if (draft.type == FileType.Photo) Kind.Photo else Kind.Audio,
            mine = true,
            text = caption.trim(),
            sentAt = clock(),
            file = StoredFile(
                id = UUID.randomUUID().toString(),
                key = Base64.getEncoder().encodeToString(FileCipher.newKey()),
                width = draft.width,
                height = draft.height,
                durationMs = draft.durationMs,
                waveform = draft.waveform,
                ready = true,
            ),
        )
        scope.launch {
            try {
                media.mkdirs()
                draft.source.copyTo(mediaFile(message), overwrite = true)
                draft.source.delete()
            } catch (_: IOException) {
                return@launch // sem espaço no aparelho
            }
            enqueue(chatId, message)
        }
    }

    /** O nome vem de um resumo do id, que a outra pessoa escolhe: ele nunca vira caminho. */
    private fun mediaFile(message: StoredMessage) =
        File(media, UUID.nameUUIDFromBytes("${message.mine}/${message.key}".toByteArray()).toString())

    override fun markRead(chatId: String) {
        scope.launch {
            val last = find(chatId)?.messages?.lastOrNull { !it.mine && it.serverId != null }?.serverId ?: return@launch
            if (last > find(chatId)!!.readId) commit(chatId) { it.copy(readId = last) }
            attempt { acknowledge(chatId) }
        }
    }

    override fun onTyping(chatId: String) {
        if (chatId == StoredChat.SELF) return
        val now = clock()
        if (now - lastTypingSent < 3_000) return
        lastTypingSent = now
        api.sendTyping(chatId)
    }

    override fun openSelfChat(): String {
        commitAll { all ->
            if (all.any { it.isSelf }) all else all + StoredChat(StoredChat.SELF, user, openedAt = clock())
        }
        return StoredChat.SELF
    }

    override suspend fun startChat(username: String): String {
        if (username.trim().removePrefix("@").equals(user.username, ignoreCase = true)) return openSelfChat()
        val chat = api.createChat(username)
        addChat(chat)
        return chat.id
    }

    override fun securityCode(chatId: String): String? {
        val chat = find(chatId)?.takeIf { !it.isSelf } ?: return null
        return chat.peerKey?.let { device.safetyNumber(chat.peer.id, it) }
    }

    // Conexão

    private suspend fun stayConnected() {
        var wait = 1_000L
        while (true) {
            attempt {
                api.listen(
                    onOpen = {
                        registerPush()
                        publishKeys()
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

    private suspend fun registerPush() {
        val token = pushToken.value ?: return
        if (token == registeredPush) return
        api.registerPush(token)
        registeredPush = token
    }

    override suspend fun fetch(): List<Chat> {
        // A falha volta como valor: uma exceção dentro do `async` derrubaria o escopo inteiro.
        val result = scope.async {
            val before = stored.value.associate { it.id to it.syncedId }
            try {
                sync()
            } catch (e: ApiException) {
                if (e.status != 401) return@async Result.failure(e)
                onUnauthorized()
            } catch (e: IOException) {
                return@async Result.failure(e)
            }
            val news = stored.value.filter { chat ->
                chat.unread > 0 && chat.messages.any { !it.mine && (it.serverId ?: 0) > (before[chat.id] ?: 0) }
            }
            Result.success(toChats(news))
        }
        return result.await().getOrThrow()
    }

    /** Deixa chaves públicas no servidor para outras pessoas conseguirem abrir conversas. */
    private suspend fun publishKeys() {
        val fresh = clock() - keysUploadedAt < KEYS_MAX_AGE
        if (fresh && api.remainingKeys() >= KEYS_MINIMUM) return
        val packages = synchronized(this) {
            val packages = device.keyPackages(KEYS_BATCH.toUInt()) to device.lastResortKeyPackage()
            // As partes secretas são gravadas antes de alguém poder usar as públicas.
            store.save(stored.value, stored.value, device.takeChanges())
            packages
        }
        api.uploadKeys(packages.first, packages.second)
        keysUploadedAt = clock()
        store.setKeysUploadedAt(keysUploadedAt)
    }

    /** Busca o que mudou enquanto o app esteve desconectado. */
    private suspend fun sync() = syncing.withLock {
        for (remote in api.chats()) sync(remote)
    }

    private suspend fun sync(remote: ChatDto) {
        addChat(remote)
        while (true) {
            val from = find(remote.id)!!.syncedId
            if (from >= remote.lastId) break
            val page = api.envelopes(remote.id, after = from)
            page.forEach(::receive)
            if (page.size < PAGE_SIZE) break
        }
        commit(remote.id) { local ->
            var chat = local.copy(
                peer = remote.peer,
                peerDeliveredId = maxOf(local.peerDeliveredId, remote.peerDeliveredId),
                peerReadId = maxOf(local.peerReadId, remote.peerReadId),
            )
            val mine = chat.candidate
            if (mine != null && remote.ready && mine.generation == remote.generation) {
                chat = chat.adopt(mine) // o servidor aceitou, mas a resposta se perdeu
            }
            if (remote.ready) {
                chat.copy(needsGroup = remote.generation !in chat.groups)
            } else {
                if (chat.candidate != null && chat.candidate.generation <= remote.generation) chat = chat.dropCandidate()
                chat.requeueUndelivered().copy(needsGroup = true)
            }
        }
        acknowledge(remote.id)
    }

    private suspend fun onEvent(event: EventDto) {
        when (event) {
            is EventDto.Envelope -> {
                val envelope = event.envelope
                if (find(envelope.chatId) == null) {
                    sync() // alguém abriu uma conversa nova
                } else {
                    receive(envelope)
                    stopTyping(envelope.chatId)
                    attempt { acknowledge(envelope.chatId) }
                }
                outbox.trySend(Unit)
            }
            is EventDto.Receipt -> commit(event.chatId) {
                it.copy(
                    peerDeliveredId = maxOf(it.peerDeliveredId, event.deliveredId),
                    peerReadId = maxOf(it.peerReadId, event.readId),
                )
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

    /** Conta ao servidor o que já está guardado aqui; só então ele apaga da fila. */
    private suspend fun acknowledge(chatId: String) {
        val chat = find(chatId) ?: return
        if (chat.readId > chat.ackedReadId) {
            api.receipt(chatId, chat.readId, read = true)
            commit(chatId) { it.copy(ackedReadId = maxOf(it.ackedReadId, chat.readId), ackedId = maxOf(it.ackedId, chat.readId)) }
        }
        if (chat.syncedId > maxOf(chat.ackedId, chat.readId)) {
            api.receipt(chatId, chat.syncedId, read = false)
            commit(chatId) { it.copy(ackedId = maxOf(it.ackedId, chat.syncedId)) }
        }
    }

    // Receber

    private fun receive(envelope: EnvelopeDto) = commit(envelope.chatId) { chat ->
        if (envelope.id <= chat.syncedId || envelope.senderId != chat.peer.id) return@commit chat
        val opened = when (envelope.kind) {
            "welcome" -> chat.join(envelope)
            "message" -> chat.open(envelope)
            else -> chat
        }
        opened.copy(syncedId = envelope.id)
    }

    private fun StoredChat.join(envelope: EnvelopeDto): StoredChat {
        val group = crypto { device.joinGroup(envelope.payload, peer.id) }
            ?: return copy(needsGroup = true, broken = true)
        val chat = if (candidate != null && candidate.generation <= envelope.generation) dropCandidate() else this
        return chat.withGroup(envelope.generation, group.id, group.peerKey)
    }

    private fun StoredChat.open(envelope: EnvelopeDto): StoredChat {
        if (messages.any { !it.mine && it.key == envelope.clientId }) return this // reenvio
        val chat = if (candidate?.generation == envelope.generation) adopt(candidate) else this
        val body = chat.groups[envelope.generation]
            ?.let { group -> crypto { device.decrypt(group, envelope.payload) } }
            ?.let { runCatching { ApiJson.decodeFromString<Body>(it.decodeToString()) }.getOrNull() }
            ?.takeIf { it.id == envelope.clientId && it.file?.isValid() != false }
        val file = body?.file
        if (file != null) downloads.trySend(Unit)
        val message = StoredMessage(
            key = envelope.clientId,
            kind = when {
                body == null -> Kind.Unreadable
                file == null -> Kind.Text
                file.type == "photo" -> Kind.Photo
                else -> Kind.Audio
            },
            mine = false,
            text = body?.text.orEmpty(),
            sentAt = minOf(body?.sentAt ?: envelope.sentAt, envelope.sentAt),
            serverId = envelope.id,
            file = file?.let {
                StoredFile(
                    it.id, it.key, it.width, it.height,
                    durationMs = it.durationMs.coerceIn(0, 60 * 60 * 1_000L),
                    waveform = it.waveform.take(60).map { level -> level.coerceIn(0, 100) },
                )
            },
        )
        return chat.copy(
            messages = chat.messages + message,
            needsGroup = chat.needsGroup || body == null,
            broken = chat.broken || body == null,
        )
    }

    /** O id entra no endereço do servidor, e a chave precisa ter o tamanho certo. */
    private fun BodyFile.isValid() = runCatching {
        (type == "photo" || type == "audio") && UUID.fromString(id).toString() == id && Base64.getDecoder().decode(key).size == 32
    }.getOrDefault(false)

    /** Baixa e abre o que falta. Devolve `false` se precisa tentar de novo. */
    private suspend fun downloadAll(): Boolean {
        for (chat in stored.value) {
            for (message in chat.messages) {
                val file = message.file?.takeIf { message.missingFile } ?: continue
                val sealed = try {
                    api.downloadFile(chat.id, file.id)
                } catch (e: ApiException) {
                    if (e.status == 401) {
                        onUnauthorized()
                        return true
                    }
                    if (e.status != 404) return false
                    null
                } catch (_: IOException) {
                    return false
                }
                val plain = sealed?.let { FileCipher.open(it, Base64.getDecoder().decode(file.key), file.id) }
                if (plain != null) {
                    try {
                        media.mkdirs()
                        val temporary = File(media, "baixando")
                        temporary.writeBytes(plain)
                        if (!temporary.renameTo(mediaFile(message))) return false
                    } catch (_: IOException) {
                        return false // sem espaço: a cópia do servidor continua lá
                    }
                }
                commit(chat.id) { c ->
                    c.change(message.key, mine = false) { it.with(file = file.copy(ready = plain != null, gone = plain == null)) }
                }
                if (plain != null) attempt { api.deleteFile(chat.id, file.id) }
            }
        }
        return true
    }

    // Grupos

    private fun StoredChat.adopt(candidate: Candidate) =
        copy(candidate = null).withGroup(candidate.generation, candidate.groupId, candidate.peerKey)

    private fun StoredChat.dropCandidate(): StoredChat {
        candidate?.let { crypto { device.deleteGroup(it.groupId) } }
        return copy(candidate = null)
    }

    private fun StoredChat.withGroup(generation: Int, groupId: String, peerKey: String): StoredChat {
        val all = groups + (generation to groupId)
        val kept = all.keys.sorted().takeLast(2).toSet()
        all.filterKeys { it !in kept }.values.forEach { old -> crypto { device.deleteGroup(old) } }
        val chat = copy(
            groups = all.filterKeys { it in kept },
            peerKey = peerKey,
            groupSince = clock(),
            sentInGroup = 0,
            needsGroup = false,
            broken = false,
        )
        if (this.peerKey == null || this.peerKey == peerKey) return chat
        val notice = StoredMessage(
            key = UUID.randomUUID().toString(),
            kind = Kind.Notice,
            mine = false,
            text = "${peer.name ?: "A pessoa"} entrou em outro aparelho. O código de segurança mudou.",
            sentAt = clock(),
        )
        return chat.requeueUndelivered().let { it.copy(messages = it.messages + notice) }
    }

    /** Devolve `false` se outro grupo tomou a vez e a conversa precisa ser conferida. */
    private suspend fun openGroup(chatId: String): Boolean {
        val chat = find(chatId)!!
        if (chat.candidate == null) {
            val claimed = api.claim(chatId)
            commit(chatId) {
                val new = device.createGroup(claimed.keyPackage, it.peer.id)
                it.copy(
                    candidate = Candidate(
                        claimed.generation, UUID.randomUUID().toString(), new.group.id, new.group.peerKey, new.welcome,
                    ),
                )
            }
        }
        val candidate = find(chatId)?.candidate ?: return true
        try {
            api.openGroup(chatId, candidate)
        } catch (e: ApiException) {
            if (e.code != "group_taken") throw e
            commit(chatId) { if (it.candidate == candidate) it.dropCandidate() else it }
            return false
        }
        commit(chatId) { if (it.candidate == candidate) it.adopt(candidate) else it }
        return true
    }

    // Enviar

    /** Envia a fila em ordem. Devolve `false` se precisa tentar de novo. */
    private suspend fun flush(): Boolean {
        var done = true
        for (id in stored.value.map { it.id }) {
            try {
                if (!flush(id)) done = false
            } catch (e: ApiException) {
                if (e.status == 401) {
                    onUnauthorized()
                    return true
                }
                done = false // a outra pessoa pode estar sem aparelho; as demais conversas seguem
            } catch (_: IOException) {
                return false
            } catch (_: CryptoException) {
                done = false // chaves recusadas: nada sai até o servidor entregar as certas
            }
        }
        return done
    }

    private suspend fun flush(chatId: String): Boolean {
        repeat(MAX_CONFLICTS) {
            if (sendAll(chatId)) return true
            sync(api.chats().find { it.id == chatId } ?: return true)
        }
        return false
    }

    /** Devolve `false` se as chaves da conversa mudaram no servidor. */
    private suspend fun sendAll(chatId: String): Boolean {
        while (true) {
            val chat = find(chatId) ?: return true
            val message = chat.messages.firstOrNull { it.pending }
            // Um grupo recém-aberto que já falhou espera um pouco, para os dois lados não trocarem chaves sem parar.
            val repair = chat.broken && clock() - chat.groupSince > REPAIR_INTERVAL
            if (message == null && !repair) return true

            val worn = chat.sentInGroup >= GROUP_MAX_MESSAGES || clock() - chat.groupSince > GROUP_MAX_AGE
            if (chat.needsGroup || worn || chat.candidate != null) {
                if (!openGroup(chatId)) return false
                continue
            }
            if (message == null) return true

            val file = message.file
            if (file != null && !file.uploaded) {
                upload(chatId, message, file)
                continue
            }

            val generation = chat.generation
            val payload = message.payload?.takeIf { message.generation == generation } ?: run {
                val body = ApiJson.encodeToString(message.toBody()).encodeToByteArray()
                val sealed = device.encrypt(chat.groups.getValue(generation), body)
                commit(chatId) { c ->
                    c.change(message.key) { it.with(payload = sealed, generation = generation) }
                        .copy(sentInGroup = c.sentInGroup + 1)
                }
                sealed
            }
            try {
                val sent = api.send(chatId, message.key, generation, payload)
                commit(chatId) { c -> c.change(message.key) { it.with(serverId = sent.id, payload = null) } }
            } catch (e: ApiException) {
                if (e.code == "group_stale") return false
                failOrRetry(chatId, message, e)
            }
        }
    }

    private suspend fun upload(chatId: String, message: StoredMessage, file: StoredFile) {
        val plain = mediaFile(message).takeIf { it.exists() }?.readBytes()
        if (plain == null) {
            commit(chatId) { c -> c.change(message.key) { it.with(failed = true) } }
            return
        }
        try {
            api.uploadFile(chatId, file.id, FileCipher.seal(plain, Base64.getDecoder().decode(file.key), file.id))
            commit(chatId) { c -> c.change(message.key) { it.with(file = file.copy(uploaded = true)) } }
        } catch (e: ApiException) {
            failOrRetry(chatId, message, e)
        }
    }

    /** Erros passageiros voltam para a fila; se o servidor recusou de vez, insistir não adianta. */
    private fun failOrRetry(chatId: String, message: StoredMessage, e: ApiException) {
        if (e.status !in 400..499 || e.status in listOf(401, 408, 429)) throw e
        commit(chatId) { c -> c.change(message.key) { it.with(failed = true, payload = null) } }
    }

    private fun StoredMessage.toBody() = Body(
        key, text, sentAt,
        file?.let {
            val type = if (kind == Kind.Photo) "photo" else "audio"
            BodyFile(type, it.id, it.key, it.width, it.height, it.durationMs, it.waveform)
        },
    )

    // Estado

    private fun find(chatId: String) = stored.value.find { it.id == chatId }

    private fun addChat(remote: ChatDto) = commitAll { all ->
        if (all.any { it.id == remote.id }) all else all + StoredChat(remote.id, remote.peer, openedAt = clock())
    }

    private fun commit(chatId: String, change: (StoredChat) -> StoredChat) =
        commitAll { all -> all.map { if (it.id == chatId) change(it) else it } }

    private fun commitAll(change: (List<StoredChat>) -> List<StoredChat>) = synchronized(this) {
        val before = stored.value
        val after = change(before)
        store.save(before, after, device.takeChanges())
        stored.value = after
    }

    /** `null` se o conteúdo não abriu, por erro ou por má-fé de quem enviou. */
    private fun <T> crypto(block: () -> T): T? = try {
        block()
    } catch (_: CryptoException) {
        null
    } catch (_: InternalException) {
        null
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

    // Mostrar na tela

    private fun toChats(all: List<StoredChat>): List<Chat> = all
        .sortedByDescending { it.lastActivity }
        .map { chat ->
            val name = chat.peer.name ?: chat.peer.username.orEmpty()
            Chat(
                contact = if (chat.isSelf) {
                    Contact(chat.id, "${me.name} (você)", avatar = null, isSelf = true)
                } else {
                    Contact(chat.id, name, avatar = null, username = chat.peer.username)
                },
                messages = chat.messages.map { message ->
                    Message(
                        id = message.key,
                        content = when (message.kind) {
                            Kind.Text -> Content.Text(message.text)
                            Kind.Notice -> Content.Notice(message.text)
                            Kind.Unreadable -> Content.Unreadable
                            Kind.Photo -> message.file!!.let {
                                val aspect = if (it.width > 0 && it.height > 0) it.width.toFloat() / it.height else 1f
                                Content.Photo(message.text, aspect, message.toMediaFile())
                            }
                            Kind.Audio -> Content.Audio(message.file!!.durationMs, message.file.waveform, message.toMediaFile())
                        },
                        time = time(message.sentAt),
                        mine = message.mine,
                        delivery = when {
                            message.failed -> Delivery.Failed
                            message.serverId == null -> Delivery.Pending
                            message.serverId <= chat.peerReadId -> Delivery.Read
                            message.serverId <= chat.peerDeliveredId -> Delivery.Delivered
                            else -> Delivery.Sent
                        },
                        day = day(message.sentAt),
                        sentAt = message.sentAt,
                    )
                },
                listTime = chat.messages.lastOrNull()?.sentAt
                    ?.let { if (day(it) == "Hoje") time(it) else day(it) }.orEmpty(),
                unread = chat.unread,
            )
        }

    private fun StoredMessage.toMediaFile(): MediaFile = when {
        file!!.ready -> MediaFile.Ready(mediaFile(this).path)
        file.gone -> MediaFile.Gone
        else -> MediaFile.Loading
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
        const val FIRST_RETRY = 5_000L
        const val LAST_RETRY = 60_000L
        const val MAX_CONFLICTS = 5
        const val DAY = 24 * 60 * 60 * 1_000L

        // Trocar as chaves de tempos em tempos limita o que um vazamento alcança.
        const val GROUP_MAX_AGE = 7 * DAY
        const val GROUP_MAX_MESSAGES = 500
        const val REPAIR_INTERVAL = 60_000L

        const val KEYS_BATCH = 30
        const val KEYS_MINIMUM = 10
        const val KEYS_MAX_AGE = 30 * DAY

        val BRAZIL: Locale = Locale.forLanguageTag("pt-BR")
        val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yy")
    }
}
