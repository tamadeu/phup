package br.com.kobbo.phup

import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.Delivery
import br.com.kobbo.phup.data.FakeChatRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FakeChatRepositoryTest {

    @Test
    fun `enviar leva a conversa para o topo e recebe resposta`() = runTest {
        val repository = FakeChatRepository(this)

        repository.send("caio", "  oi  ")

        val top = repository.chats.value.first()
        assertEquals("caio", top.contact.id)
        assertEquals(Content.Text("oi"), top.messages.last().content)
        assertEquals(Delivery.Delivered, top.messages.last().delivery)

        advanceTimeBy(700)
        assertTrue("caio" in repository.typing.value)
        assertEquals(Delivery.Read, repository.chats.value.first().messages.last().delivery)

        advanceUntilIdle()
        assertFalse("caio" in repository.typing.value)
        assertFalse(repository.chats.value.first().messages.last().mine)
        assertEquals(1, repository.chats.value.first().unread)
    }

    @Test
    fun `mensagem vazia nao e enviada`() = runTest {
        val repository = FakeChatRepository(this)
        val before = repository.chats.value

        repository.send("bia", "   ")

        assertEquals(before, repository.chats.value)
    }

    @Test
    fun `abrir a conversa zera as nao lidas`() = runTest {
        val repository = FakeChatRepository(this)

        repository.markRead("bia")

        assertEquals(0, repository.chats.value.first { it.contact.id == "bia" }.unread)
    }
}
