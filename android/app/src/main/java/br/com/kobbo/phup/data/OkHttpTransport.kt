package br.com.kobbo.phup.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call as HttpCall
import okhttp3.Callback
import okhttp3.Headers.Companion.toHeaders
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

class OkHttpTransport(private val client: OkHttpClient) : Http {
    private val files = client.newBuilder().callTimeout(FILE_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()

    override suspend fun execute(method: String, url: String, headers: Map<String, String>, body: ByteArray?, slow: Boolean): HttpReply {
        val request = Request.Builder().url(url).headers(headers.toHeaders()).method(method, body?.toRequestBody()).build()
        return suspendCancellableCoroutine { continuation ->
            val call = (if (slow) files else client).newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: HttpCall, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: HttpCall, response: Response) {
                    runCatching { response.use { HttpReply(it.code, it.body?.bytes() ?: ByteArray(0)) } }
                        .fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
    }

    override fun open(url: String, headers: Map<String, String>, listener: SocketListener): Socket {
        val over = AtomicBoolean()
        val events = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen(OpenSocket(webSocket))

            override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(text)

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (over.compareAndSet(false, true)) listener.onClosed(null, null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (over.compareAndSet(false, true)) listener.onClosed(response?.code, t)
            }
        }
        return OpenSocket(client.newWebSocket(Request.Builder().url(url).headers(headers.toHeaders()).build(), events))
    }

    private class OpenSocket(private val socket: WebSocket) : Socket {
        override fun send(text: String) = socket.send(text)

        override fun close() = socket.cancel()
    }

    companion object {
        fun client(): OkHttpClient = OkHttpClient.Builder()
            .callTimeout(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .pingInterval(PING_MS, TimeUnit.MILLISECONDS)
            .build()
    }
}

/** Separado da conexão com o Phup, para nada da conta ir junto. */
val webClient: OkHttpClient by lazy { OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build() }

actual val publicWeb: Http by lazy { OkHttpTransport(webClient) }
