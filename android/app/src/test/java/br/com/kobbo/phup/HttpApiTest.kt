package br.com.kobbo.phup

import br.com.kobbo.phup.data.ApiException
import br.com.kobbo.phup.data.ApiJson
import br.com.kobbo.phup.data.EventDto
import br.com.kobbo.phup.data.HttpApi
import br.com.kobbo.phup.data.OkHttpTransport
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpApiTest {
    /** Roda [test] com a conexão aberta. O servidor responde a cada envio com [reply]; `null` é silêncio. */
    private fun connected(reply: (WebSocket, Long) -> String?, test: suspend (HttpApi, MockWebServer) -> Unit) {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) = Unit

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val id = Regex("\"request_id\":(\\d+)").find(text)!!.groupValues[1].toLong()
                        reply(webSocket, id)?.let(webSocket::send)
                    }
                }),
            )
            server.enqueue(MockResponse().setBody("""{"id":9,"sent_at":1}"""))
            val api = HttpApi(server.url("/").toString().trimEnd('/'), OkHttpTransport(OkHttpClient()), "token")
            runBlocking(Dispatchers.IO) {
                val open = CompletableDeferred<Unit>()
                val connection = launch { runCatching { api.listen(onOpen = { open.complete(Unit) }, onEvent = {}) } }
                open.await()
                server.takeRequest()
                test(api, server)
                connection.cancel()
            }
        }
    }

    @Test
    fun `envia pela conexao aberta sem pedido novo`() = connected({ _, id -> """{"type":"sent","request_id":$id,"id":5,"sent_at":7}""" }) { api, server ->
        repeat(3) { assertEquals(5L, api.send("c", "m", 1, byteArrayOf(1), silent = false).id) }
        assertEquals(null, server.takeRequest(200, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `a recusa chega como erro do servidor`() = connected(
        { _, id -> """{"type":"refused","request_id":$id,"status":409,"code":"group_stale","message":"x"}""" },
    ) { api, _ ->
        val error = runCatching { api.send("c", "m", 1, byteArrayOf(1), silent = false) }.exceptionOrNull() as ApiException
        assertEquals("group_stale", error.code)
    }

    @Test
    fun `sem resposta ou com a conexao caindo vai por HTTP`() {
        for (reply in listOf<(WebSocket, Long) -> String?>({ _, _ -> null }, { socket, _ -> socket.cancel(); null })) {
            connected(reply) { api, server ->
                assertEquals(9L, api.send("c", "m", 1, byteArrayOf(1), silent = true).id)
                assertTrue(server.takeRequest().path!!.endsWith("/chats/c/messages"))
            }
        }
    }

    @Test
    fun `manda o documento e le o guardiao e os pedidos`() = MockWebServer().use { server ->
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setBody("""{"verified":true,"adult":false,"required":true,"guardian":{"id":"m","username":"mae","name":"Marta"},"documents":true}"""))
        server.enqueue(MockResponse().setBody("""[{"id":"p","status":"pending","created_at":1,"group":false,"people":[{"id":"b","username":"beto","name":"Beto"}],"asked_by":null}]"""))
        val api = HttpApi(server.url("/").toString().trimEnd('/'), OkHttpTransport(OkHttpClient()), "token")
        runBlocking {
            api.sendDocument(byteArrayOf(1, 2, 3), null)
            val sent = server.takeRequest()
            assertEquals("/v1/age", sent.path)
            assertEquals("""{"front":"AQID"}""", sent.body.readUtf8())
            assertEquals("Marta", api.guardian().guardian?.name)
            assertTrue(api.approvals("l").single().pending)
        }
    }

    @Test
    fun `entende o aviso do guardiao`() {
        assertEquals(EventDto.Guardian, ApiJson.decodeFromString<EventDto>("""{"type":"guardian"}"""))
    }
}
