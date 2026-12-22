package br.com.kobbo.phup

import br.com.kobbo.phup.data.ApiException
import br.com.kobbo.phup.data.ChatApi
import br.com.kobbo.phup.data.ChatDto
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.Delivery
import br.com.kobbo.phup.data.EventDto
import br.com.kobbo.phup.data.MessageDto
import br.com.kobbo.phup.data.PAGE_SIZE
import br.com.kobbo.phup.data.RemoteChatRepository
import br.com.kobbo.phup.data.UserDto
import java.io.File
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Servidor de mentira com uma única conversa, entre "eu" e "bia". */
private class FakeApi : ChatApi {
    val log = mutableListOf<MessageDto>()
    val receipts = mutableListOf<Pair<Long, Boolean>>()
    var online = true
    var expired = false
    var myRead = 0L
    private var events = Channel<EventDto>(Channel.UNLIMITED)

    fun post(sender: String, text: String, clientId: String = "c${log.size}"): MessageDto {
        log.find { it.clientId == clientId }?.let { return it }
        val message = MessageDto(log.size + 1L, CHAT, sender, clientId, text, 1_000L * log.size)
        log += message
        if (online) events.trySend(EventDto.Message(message))
        return message
    }

    fun emit(event: EventDto) = events.trySend(event)

    fun drop() {
        online = false
        events.close()
    }

    private fun check() {
        if (expired) throw ApiException(401, "")
        if (!online) throw IOException()
    }

    override suspend fun chats(): List<ChatDto> {
        check()
        val unread = log.count { it.senderId != "eu" && it.id > myRead }
        return listOf(ChatDto(CHAT, UserDto("bia", "bia", "Bia"), log.lastOrNull(), unread, myRead, 0, 0))
    }

    override suspend fun createChat(username: String) = chats().single()

    override suspend fun messages(chatId: String, after: Long?, before: Long?): List<MessageDto> {
        check()
        return if (after != null) log.filter { it.id > after }.take(PAGE_SIZE)
        else log.filter { it.id < (before ?: Long.MAX_VALUE) }.takeLast(PAGE_SIZE)
    }

    override suspend fun send(chatId: String, clientId: String, text: String): MessageDto {
        check()
        return post("eu", text, clientId)
    }

    override suspend fun receipt(chatId: String, messageId: Long, read: Boolean) {
        check()
        receipts += messageId to read
        if (read) myRead = maxOf(myRead, messageId)
    }

    override suspend fun listen(onOpen: suspend () -> Unit, onEvent: suspend (EventDto) -> Unit) {
        check()
        events = Channel(Channel.UNLIMITED)
        onOpen()
        for (event in events) onEvent(event)
        throw IOException()
    }

    override fun sendTyping(chatId: String) = Unit

    companion object {
        const val CHAT = "conversa"
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteChatRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val api = FakeApi()
    private var signedOut = false

    private fun TestScope.repository(file: File = folder.newFile()) = RemoteChatRepository(
        api, UserDto("eu", "eu", "Eu"), file, MutableStateFlow(true), backgroundScope, { signedOut = true },
    ).also { runCurrent() }

    private fun RemoteChatRepository.texts() =
        chats.value.single().messages.map { (it.content as Content.Text).text }

    @Test
    fun `mostra mensagem nova e avisa que chegou e que foi lida`() = runTest {
        api.post("bia", "oi")
        val repository = repository()
        assertEquals(1, repository.chats.value.single().unread)

        api.post("bia", "tudo bem?")
        runCurrent()
        assertEquals(listOf("oi", "tudo bem?"), repository.texts())
        assertEquals(2, repository.chats.value.single().unread)

        repository.markRead(FakeApi.CHAT)
        runCurrent()
        assertEquals(0, repository.chats.value.single().unread)
        assertEquals(listOf(1L to false, 2L to false, 2L to true), api.receipts)
    }

    @Test
    fun `mensagem escrita sem rede espera e depois sai uma vez so`() = runTest {
        val repository = repository()
        api.drop()
        repository.send(FakeApi.CHAT, "cheguei")
        runCurrent()
        assertEquals(Delivery.Pending, repository.chats.value.single().messages.single().delivery)

        // Enquanto estamos fora do ar, a outra pessoa escreve antes de a nossa chegar.
        api.post("bia", "cade voce?")
        api.online = true
        advanceTimeBy(60_000)
        runCurrent()

        assertEquals(listOf("cade voce?", "cheguei"), repository.texts())
        assertEquals(Delivery.Sent, repository.chats.value.single().messages.last().delivery)
        assertEquals(2, api.log.size)
    }

    @Test
    fun `busca varias paginas perdidas e o historico antigo`() = runTest {
        repeat(70) { api.post("bia", "a$it") }
        val repository = repository()
        assertEquals("a20", repository.texts().first())
        repository.loadOlder(FakeApi.CHAT)
        runCurrent()
        assertEquals(70, repository.texts().size)

        api.drop()
        runCurrent()
        repeat(120) { api.post("bia", "b$it") }
        api.online = true
        advanceTimeBy(60_000)
        assertEquals(190, repository.texts().size)
        assertEquals("b119", repository.texts().last())
    }

    @Test
    fun `recibos mudam o estado da mensagem`() = runTest {
        val repository = repository()
        repository.send(FakeApi.CHAT, "oi")
        runCurrent()
        val state = { repository.chats.value.single().messages.single().delivery }
        assertEquals(Delivery.Sent, state())
        api.emit(EventDto.Receipt(FakeApi.CHAT, "bia", deliveredId = 1, readId = 0))
        runCurrent()
        assertEquals(Delivery.Delivered, state())
        api.emit(EventDto.Receipt(FakeApi.CHAT, "bia", deliveredId = 1, readId = 1))
        runCurrent()
        assertEquals(Delivery.Read, state())
    }

    @Test
    fun `conversas e fila continuam no aparelho ao reabrir`() = runTest {
        api.post("bia", "oi")
        val file = folder.newFile()
        val first = repository(file)
        api.drop()
        first.send(FakeApi.CHAT, "volto ja")
        runCurrent()

        assertEquals(listOf("oi", "volto ja"), repository(file).texts())
    }

    @Test
    fun `sessao encerrada no servidor sai da conta`() = runTest {
        api.expired = true
        repository()
        assertTrue(signedOut)
    }
}
