package br.com.kobbo.phup

import br.com.kobbo.phup.data.ApiException
import br.com.kobbo.phup.data.Candidate
import br.com.kobbo.phup.data.ChatApi
import br.com.kobbo.phup.data.ChatDto
import br.com.kobbo.phup.data.ChatStore
import br.com.kobbo.phup.data.ClaimDto
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.Delivery
import br.com.kobbo.phup.data.EnvelopeDto
import br.com.kobbo.phup.data.EventDto
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.FileType
import br.com.kobbo.phup.data.MediaFile
import br.com.kobbo.phup.data.PAGE_SIZE
import br.com.kobbo.phup.data.RemoteChatRepository
import br.com.kobbo.phup.data.SentDto
import br.com.kobbo.phup.data.Snapshot
import br.com.kobbo.phup.data.StoredChat
import br.com.kobbo.phup.data.UserDto
import br.com.kobbo.phup.data.summary
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.phup_crypto.Change

private const val CHAT = "conversa"

private class MemoryStore : ChatStore {
    private var deviceId: String? = null
    private var crypto = emptyList<Change>()
    private var chats = emptyList<StoredChat>()
    private var uploadedAt = 0L

    override fun load() = Snapshot(deviceId, crypto, chats, uploadedAt)

    override fun save(before: List<StoredChat>, after: List<StoredChat>, crypto: List<Change>) {
        // O SQLite só regrava o fim da lista e o que mudou no lugar; nada pode sumir ou trocar de posição.
        for (chat in before) {
            val now = after.first { it.id == chat.id }.messages
            check(chat.messages.map { it.key } == now.take(chat.messages.size).map { it.key })
        }
        val changed = crypto.map { it.key.toList() }.toSet()
        this.crypto = this.crypto.filter { it.key.toList() !in changed } + crypto.filter { it.value != null }
        chats = after
    }

    override fun startDevice(deviceId: String, chats: List<StoredChat>, crypto: List<Change>) {
        this.deviceId = deviceId
        this.crypto = crypto
        this.chats = chats
        uploadedAt = 0
    }

    override fun setKeysUploadedAt(time: Long) {
        uploadedAt = time
    }
}

/** As mesmas regras do servidor em Rust, para uma conversa entre "ana" e "beto". */
private class FakeServer {
    val queue = mutableListOf<EnvelopeDto>()
    val everything = mutableListOf<EnvelopeDto>()
    val files = mutableMapOf<String, ByteArray>()
    var generation = 0
    var ready = false
    private var groupClientId: String? = null
    private val devices = mutableMapOf<String, FakeApi>()
    private val delivered = mutableMapOf("ana" to 0L, "beto" to 0L)
    private val read = mutableMapOf("ana" to 0L, "beto" to 0L)

    private fun other(user: String) = if (user == "ana") "beto" else "ana"

    /** Uma pessoa entra em um aparelho, e o anterior dela perde a sessão. */
    fun login(user: String): FakeApi {
        devices.remove(user)?.expire()
        if (ready) {
            ready = false
            generation++
        }
        queue.removeAll { it.senderId != user }
        return FakeApi(user).also { devices[user] = it }
    }

    inner class FakeApi(private val user: String) : ChatApi {
        var online = true
        var loseNextReply = false
        private var expired = false
        private var events: Channel<EventDto>? = null
        val packages = mutableListOf<ByteArray>()
        var push: String? = null
        private var reserve: ByteArray? = null

        fun drop() {
            online = false
            events?.close()
        }

        fun expire() {
            expired = true
            events?.close()
        }

        fun deliver(event: EventDto) {
            events?.trySend(event)
        }

        private fun check() {
            if (!online) throw IOException()
            if (expired) throw ApiException(401, "unauthorized", "")
        }

        private fun reply() {
            if (loseNextReply) {
                loseNextReply = false
                throw IOException()
            }
        }

        override suspend fun remainingKeys(): Int {
            check()
            return packages.size
        }

        override suspend fun registerPush(token: String) {
            check()
            push = token
        }

        override suspend fun uploadKeys(keyPackages: List<ByteArray>, lastResort: ByteArray) {
            check()
            packages.clear()
            packages += keyPackages
            reserve = lastResort
        }

        override suspend fun chats(): List<ChatDto> {
            check()
            val peer = other(user)
            return listOf(
                ChatDto(
                    CHAT, UserDto(peer, peer, peer.replaceFirstChar(Char::uppercase)), everything.size.toLong(),
                    generation, ready, delivered.getValue(peer), read.getValue(peer),
                ),
            )
        }

        override suspend fun createChat(username: String) = chats().single()

        override suspend fun claim(chatId: String): ClaimDto {
            check()
            val device = devices[other(user)]
            val data = device?.packages?.removeFirstOrNull() ?: device?.reserve
                ?: throw ApiException(409, "peer_without_device", "")
            return ClaimDto(generation + 1, data)
        }

        private fun post(kind: String, clientId: String, payload: ByteArray): EnvelopeDto {
            val envelope = EnvelopeDto(everything.size + 1L, CHAT, user, clientId, kind, generation, payload, Long.MAX_VALUE)
            queue += envelope
            everything += envelope
            devices[other(user)]?.deliver(EventDto.Envelope(envelope))
            return envelope
        }

        override suspend fun openGroup(chatId: String, group: Candidate) {
            check()
            if (ready && generation == group.generation && groupClientId == group.clientId) return
            if (generation + 1 != group.generation) throw ApiException(409, "group_taken", "")
            generation = group.generation
            ready = true
            groupClientId = group.clientId
            post("welcome", group.clientId, group.welcome)
            reply()
        }

        override suspend fun envelopes(chatId: String, after: Long): List<EnvelopeDto> {
            check()
            return queue.filter { it.senderId != user && it.id > after }.take(PAGE_SIZE)
        }

        override suspend fun send(chatId: String, clientId: String, generation: Int, payload: ByteArray): SentDto {
            check()
            if (!ready || this@FakeServer.generation != generation) throw ApiException(409, "group_stale", "")
            val envelope = queue.find { it.clientId == clientId } ?: post("message", clientId, payload)
            reply()
            return SentDto(envelope.id, envelope.sentAt)
        }

        override suspend fun uploadFile(chatId: String, fileId: String, data: ByteArray) {
            check()
            files.putIfAbsent(fileId, data)
            reply()
        }

        override suspend fun downloadFile(chatId: String, fileId: String): ByteArray {
            check()
            return files[fileId] ?: throw ApiException(404, "file_gone", "")
        }

        override suspend fun deleteFile(chatId: String, fileId: String) {
            check()
            files -= fileId
        }

        override suspend fun receipt(chatId: String, messageId: Long, read: Boolean) {
            check()
            delivered[user] = maxOf(delivered.getValue(user), messageId)
            if (read) this@FakeServer.read[user] = maxOf(this@FakeServer.read.getValue(user), messageId)
            queue.removeAll { it.senderId != user && it.id <= messageId }
            val event = EventDto.Receipt(CHAT, delivered.getValue(user), this@FakeServer.read.getValue(user))
            devices[other(user)]?.deliver(event)
        }

        override suspend fun listen(onOpen: suspend () -> Unit, onEvent: suspend (EventDto) -> Unit) {
            check()
            val channel = Channel<EventDto>(Channel.UNLIMITED)
            events = channel
            onOpen()
            for (event in channel) onEvent(event)
            throw IOException()
        }

        override fun sendTyping(chatId: String) = deliver(EventDto.Typing(CHAT))
    }
}

/** O app de uma pessoa em um aparelho. */
private class Phone(
    test: TestScope,
    server: FakeServer,
    user: String,
    device: String,
    val store: MemoryStore = MemoryStore(),
    val api: FakeServer.FakeApi = server.login(user),
) {
    var signedOut = false
    val foreground = MutableStateFlow(true)
    val media = createTempDirectory("midia").toFile().apply { deleteOnExit() }
    val scope = CoroutineScope(test.backgroundScope.coroutineContext + Job(test.backgroundScope.coroutineContext[Job]))
    val repository = RemoteChatRepository(
        api, UserDto(user, user, user), device, store, media, foreground, MutableStateFlow("endereco-$device"), scope,
        onUnauthorized = {
            signedOut = true
            scope.cancel()
        },
        clock = { 1_000_000_000L + test.currentTime },
    )

    val messages get() = repository.chats.value.single().messages
    val texts get() = messages.map { it.content.summary() }
    fun say(text: String) = repository.send(CHAT, text)
}

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteChatRepositoryTest {
    private val server = FakeServer()

    private fun TestScope.phones(): Pair<Phone, Phone> {
        val pair = Phone(this, server, "ana", "a1") to Phone(this, server, "beto", "b1")
        runCurrent()
        return pair
    }

    @Test
    fun `conversa nos dois sentidos sem o servidor ver o texto`() = runTest {
        val (ana, beto) = phones()
        ana.say("o segredo do bolo")
        runCurrent()
        beto.say("anotado")
        runCurrent()

        for (phone in listOf(ana, beto)) assertEquals(listOf("o segredo do bolo", "anotado"), phone.texts)
        assertEquals(Delivery.Delivered, ana.messages.first().delivery)
        assertEquals(1, beto.repository.chats.value.single().unread)
        beto.repository.markRead(CHAT)
        runCurrent()
        assertEquals(Delivery.Read, ana.messages.first().delivery)
        assertEquals(0, beto.repository.chats.value.single().unread)

        assertEquals(1, server.generation)
        assertEquals(emptyList<EnvelopeDto>(), server.queue)
        assertTrue(server.everything.none { "segredo" in String(it.payload, Charsets.ISO_8859_1) })
        val code = ana.repository.securityCode(CHAT)
        assertNotNull(code)
        assertEquals(code, beto.repository.securityCode(CHAT))
    }

    @Test
    fun `mensagem escrita sem rede espera e chega uma vez so`() = runTest {
        val (ana, beto) = phones()
        ana.say("oi")
        runCurrent()
        ana.api.drop()
        ana.say("cheguei")
        runCurrent()
        assertEquals(Delivery.Pending, ana.messages.last().delivery)
        beto.say("cade voce?")
        runCurrent()

        ana.api.online = true
        ana.api.loseNextReply = true // chega ao servidor, mas a resposta se perde
        advanceTimeBy(200_000)

        assertEquals(listOf("oi", "cade voce?", "cheguei"), beto.texts)
        assertEquals(listOf("oi", "cheguei", "cade voce?"), ana.texts)
        assertEquals(Delivery.Delivered, ana.messages[1].delivery)
    }

    @Test
    fun `os dois comecam a conversa ao mesmo tempo`() = runTest {
        val (ana, beto) = phones()
        ana.say("eu primeiro")
        beto.say("nao, eu")
        advanceTimeBy(120_000)
        assertEquals(setOf("eu primeiro", "nao, eu"), ana.texts.toSet())
        assertEquals(setOf("eu primeiro", "nao, eu"), beto.texts.toSet())
        assertEquals(emptyList<EnvelopeDto>(), server.queue)
    }

    @Test
    fun `resposta perdida ao abrir o grupo nao atrapalha`() = runTest {
        val (ana, beto) = phones()
        ana.api.loseNextReply = true
        ana.say("oi")
        advanceTimeBy(120_000)
        assertEquals(listOf("oi"), beto.texts)
        assertEquals(1, server.generation)
    }

    @Test
    fun `troca de aparelho avisa e reenvia o que se perdeu`() = runTest {
        val (ana, beto) = phones()
        ana.say("antiga")
        runCurrent()
        val code = ana.repository.securityCode(CHAT)
        beto.api.drop()
        ana.say("no caminho")
        runCurrent()
        assertEquals(Delivery.Sent, ana.messages.last().delivery)

        val novo = Phone(this, server, "beto", "b2")
        beto.api.online = true
        advanceTimeBy(60_000)
        assertTrue(beto.signedOut)
        ana.say("e agora?")
        advanceTimeBy(120_000)

        // O aparelho novo não tem o histórico, mas recebe o que o antigo não chegou a receber.
        assertEquals(listOf("no caminho", "e agora?"), novo.texts)
        assertTrue(ana.messages.any { it.content is Content.Notice })
        assertNotEquals(code, ana.repository.securityCode(CHAT))
        assertEquals(ana.repository.securityCode(CHAT), novo.repository.securityCode(CHAT))

        novo.say("cheguei")
        runCurrent()
        assertEquals("cheguei", ana.texts.last())
    }

    @Test
    fun `voltar ao mesmo aparelho mantem o historico`() = runTest {
        val (ana, beto) = phones()
        ana.say("oi")
        runCurrent()
        beto.scope.cancel()
        val volta = Phone(this, server, "beto", "b2", store = beto.store)
        runCurrent()
        volta.say("voltei")
        advanceTimeBy(120_000)
        assertEquals(listOf("oi", "voltei"), volta.texts)
        assertEquals("voltei", ana.texts.last())
    }

    @Test
    fun `reabrir o app continua de onde parou`() = runTest {
        val (ana, beto) = phones()
        ana.say("um")
        runCurrent()
        ana.api.drop()
        ana.say("dois")
        runCurrent()
        ana.scope.cancel()

        ana.api.online = true
        val reaberto = Phone(this, server, "ana", "a1", ana.store, ana.api)
        advanceTimeBy(60_000)
        beto.say("tres")
        runCurrent()
        assertEquals(listOf("um", "dois", "tres"), beto.texts)
        assertEquals(listOf("um", "dois", "tres"), reaberto.texts)
        assertEquals(1, server.generation)
    }

    @Test
    fun `recebe varias paginas perdidas em ordem`() = runTest {
        val (ana, beto) = phones()
        ana.say("oi")
        runCurrent()
        beto.api.drop()
        repeat(120) { ana.say("$it") }
        runCurrent()
        beto.api.online = true
        advanceTimeBy(60_000)
        assertEquals(listOf("oi") + List(120) { "$it" }, beto.texts)
        assertEquals(emptyList<EnvelopeDto>(), server.queue)
    }

    @Test
    fun `conteudo adulterado aparece como ilegivel e a conversa se recupera`() = runTest {
        val (ana, beto) = phones()
        ana.say("oi")
        runCurrent()
        val fake = EnvelopeDto(
            server.everything.size + 1L, CHAT, "ana", "x", "message", server.generation, ByteArray(200), 0,
        )
        server.everything += fake
        beto.api.deliver(EventDto.Envelope(fake))
        runCurrent()
        assertTrue(beto.messages.last().content is Content.Unreadable)

        advanceTimeBy(120_000)
        beto.say("nao abriu")
        advanceTimeBy(120_000)
        ana.say("e agora?")
        advanceTimeBy(120_000)
        assertEquals("nao abriu", ana.texts[1])
        assertEquals("e agora?", beto.texts.last())
        assertFalse(ana.messages.any { it.content is Content.Notice })
    }

    @Test
    fun `com o app fechado busca as mensagens uma vez e conta quem escreveu`() = runTest {
        val (ana, beto) = phones()
        assertEquals("endereco-b1", beto.api.push)
        ana.say("oi")
        runCurrent()
        beto.foreground.value = false
        runCurrent()

        ana.say("esta ai?")
        runCurrent()
        assertEquals(listOf("oi"), beto.texts)
        val news = beto.repository.fetch().single()
        assertEquals(listOf("oi", "esta ai?"), news.messages.map { it.content.summary() })
        assertEquals(2, news.unread)
        runCurrent()
        assertEquals(Delivery.Delivered, ana.messages.last().delivery)
        assertEquals(emptyList<Any>(), beto.repository.fetch())

        beto.api.online = false
        assertTrue(runCatching { beto.repository.fetch() }.exceptionOrNull() is IOException)
    }

    private fun photo(content: String) =
        FileDraft(FileType.Photo, File.createTempFile("foto", ".jpg").apply { writeText(content) }, 400, 300)

    private fun Phone.file(index: Int) = when (val content = messages[index].content) {
        is Content.Photo -> content.file
        is Content.Audio -> content.file
        else -> error("sem arquivo")
    }

    @Test
    fun `foto e audio chegam cifrados e somem do servidor`() = runTest {
        val (ana, beto) = phones()
        beto.api.drop()
        ana.api.loseNextReply = true // o envio do arquivo é repetido
        ana.repository.sendFile(CHAT, photo("imagem da praia"), " Olha! ")
        val voice = File.createTempFile("voz", ".m4a").apply { writeText("minha voz") }
        ana.repository.sendFile(CHAT, FileDraft(FileType.Audio, voice, durationMs = 4_200, waveform = listOf(10, 90)), "")
        advanceTimeBy(60_000)

        assertEquals(listOf(Delivery.Sent, Delivery.Sent), ana.messages.map { it.delivery })
        assertFalse(voice.exists())
        assertEquals(2, server.files.size)
        assertTrue(server.files.values.none { "praia" in String(it, Charsets.ISO_8859_1) })

        beto.api.online = true
        advanceTimeBy(120_000)
        val received = beto.messages[0].content as Content.Photo
        assertEquals("Olha!", received.caption)
        assertEquals(4f / 3, received.aspect)
        assertEquals("imagem da praia", File((received.file as MediaFile.Ready).path).readText())
        assertEquals("Áudio, 0:04", beto.texts[1])
        assertEquals("minha voz", File((beto.file(1) as MediaFile.Ready).path).readText())
        assertEquals(emptyMap<String, ByteArray>(), server.files)
    }

    @Test
    fun `arquivo vencido ou alterado aparece como indisponivel`() = runTest {
        val (ana, beto) = phones()
        beto.api.drop()
        ana.repository.sendFile(CHAT, photo("um"), "")
        ana.repository.sendFile(CHAT, photo("dois"), "")
        advanceTimeBy(60_000)
        val ids = server.files.keys.toList()
        server.files -= ids[0]
        server.files[ids[1]]!![20]++
        beto.api.online = true
        advanceTimeBy(120_000)
        assertEquals(listOf(MediaFile.Gone, MediaFile.Gone), listOf(beto.file(0), beto.file(1)))
        ana.say("e o texto?")
        advanceTimeBy(120_000)
        assertEquals("e o texto?", beto.texts.last())
    }

    @Test
    fun `foto que nao chegou ao aparelho antigo vai para o novo`() = runTest {
        val (ana, beto) = phones()
        ana.say("oi")
        runCurrent()
        beto.api.drop()
        ana.repository.sendFile(CHAT, photo("praia"), "")
        advanceTimeBy(60_000)
        val novo = Phone(this, server, "beto", "b2")
        ana.say("viu?")
        advanceTimeBy(120_000)
        assertEquals(listOf("Foto", "viu?"), novo.texts)
        assertEquals("praia", File((novo.file(0) as MediaFile.Ready).path).readText())
    }

    @Test
    fun `conversa consigo funciona sem rede e nao passa pelo servidor`() = runTest {
        val (ana, beto) = phones()
        ana.say("oi")
        runCurrent()
        val before = server.everything.size
        ana.api.drop()

        // Escrever o próprio usuário também leva para cá.
        val id = ana.repository.startChat(" @Ana ")
        assertEquals(id, ana.repository.openSelfChat())
        ana.repository.send(id, "comprar pão")
        ana.repository.sendFile(id, photo("lista"), "")
        ana.repository.onTyping(id)
        ana.repository.markRead(id)
        runCurrent()
        ana.api.online = true
        advanceTimeBy(120_000)

        ana.scope.cancel()
        val reaberto = Phone(this, server, "ana", "a1", ana.store, ana.api)
        runCurrent()
        for (phone in listOf(ana, reaberto)) {
            val self = phone.repository.chats.value.first { it.contact.isSelf }
            assertEquals(listOf("comprar pão", "Foto"), self.messages.map { it.content.summary() })
            assertEquals(0, self.unread)
        }
        assertEquals(before, server.everything.size)
        assertEquals(emptyMap<String, ByteArray>(), server.files)
        assertEquals(null, ana.repository.securityCode(id))
        beto.say("e aí?")
        runCurrent()
        assertEquals("e aí?", reaberto.repository.chats.value.first { !it.contact.isSelf }.messages.last().content.summary())
    }

    @Test
    fun `troca as chaves depois de uma semana`() = runTest {
        val (ana, beto) = phones()
        ana.say("oi")
        runCurrent()
        advanceTimeBy(8L * 24 * 60 * 60 * 1_000)
        beto.say("sumida!")
        runCurrent()
        ana.say("pois e")
        runCurrent()
        assertEquals(2, server.generation)
        assertEquals(listOf("oi", "sumida!", "pois e"), beto.texts)
        assertEquals(listOf("oi", "sumida!", "pois e"), ana.texts)
    }
}
