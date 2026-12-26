package br.com.kobbo.phup

import br.com.kobbo.phup.data.ApiException
import br.com.kobbo.phup.data.EventDto
import br.com.kobbo.phup.data.HttpApi
import br.com.kobbo.phup.data.UrlSessionTransport
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException

/** Contra o servidor de mentira em ios/servidor_teste.py, que precisa estar rodando. */
class UrlSessionTransportTest {
    private fun api(token: String = "certo") = HttpApi("http://127.0.0.1:8765", UrlSessionTransport(), token)

    private fun check(block: suspend () -> Unit) = runBlocking { withTimeout(20_000) { block() } }

    @Test
    fun levaOTokenELeAResposta() = check { assertEquals(7, api().remainingKeys()) }

    @Test
    fun contaOErroDoServidor() = check {
        val error = assertFailsWith<ApiException> { api("errado").remainingKeys() }
        assertEquals(401, error.status)
        assertEquals("Entre de novo.", error.message)
    }

    @Test
    fun enviaEBaixaArquivos() = check {
        val bytes = ByteArray(300_000) { it.toByte() }
        api().uploadFile("c", "f", bytes)
        assertContentEquals(bytes, api().downloadFile("c", "f"))
    }

    @Test
    fun semServidorEFalhaDeRede() = check {
        assertFailsWith<IOException> { HttpApi("http://127.0.0.1:1", UrlSessionTransport(), "certo").remainingKeys() }
    }

    @Test
    fun conversaPelaConexaoAberta() = runBlocking {
        withTimeout(20_000) {
            val api = api()
            val opened = CompletableDeferred<Unit>()
            val event = CompletableDeferred<EventDto>()
            val listening = async { runCatching { api.listen({ opened.complete(Unit) }, { event.complete(it) }) } }
            opened.await()
            assertIs<EventDto.Guardian>(event.await())
            // O servidor de mentira só aceita mensagens por aqui.
            assertEquals(42, api.send("c", "m", 1, byteArrayOf(1, 2), silent = false).id)
            listening.cancel()
        }
    }

    @Test
    fun conexaoRecusada() = check {
        val error = assertFailsWith<ApiException> { api("errado").listen({}, {}) }
        assertEquals(401, error.status)
    }
}
