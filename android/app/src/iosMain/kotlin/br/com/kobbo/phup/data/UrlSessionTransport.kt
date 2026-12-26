package br.com.kobbo.phup.data

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.io.IOException
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLSessionWebSocketCloseCode
import platform.Foundation.NSURLSessionWebSocketDelegateProtocol
import platform.Foundation.NSURLSessionWebSocketMessage
import platform.Foundation.NSURLSessionWebSocketTask
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.darwin.NSObject

actual val publicWeb: Http by lazy { UrlSessionTransport() }

class UrlSessionTransport : Http {
    private val calls = NSURLSession.sessionWithConfiguration(configuration(CALL_TIMEOUT_MS))
    private val files = NSURLSession.sessionWithConfiguration(configuration(FILE_TIMEOUT_MS))

    override suspend fun execute(method: String, url: String, headers: Map<String, String>, body: ByteArray?, slow: Boolean): HttpReply {
        val request = request(url, headers).apply {
            setHTTPMethod(method)
            if (body != null) setHTTPBody(body.toNSData())
        }
        return suspendCancellableCoroutine { continuation ->
            val task = (if (slow) files else calls).dataTaskWithRequest(request) { data, response, error ->
                val status = (response as? NSHTTPURLResponse)?.statusCode?.toInt()
                if (error != null || status == null) {
                    continuation.resumeWithException(error.toException())
                } else {
                    continuation.resume(HttpReply(status, data?.toByteArray() ?: ByteArray(0)))
                }
            }
            continuation.invokeOnCancellation { task.cancel() }
            task.resume()
        }
    }

    override fun open(url: String, headers: Map<String, String>, listener: SocketListener): Socket =
        UrlSessionSocket(request(url.replaceFirst("http", "ws"), headers), listener)
}

private class UrlSessionSocket(request: NSMutableURLRequest, private val listener: SocketListener) : Socket {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val over = MutableStateFlow(false)

    private val events = object : NSObject(), NSURLSessionWebSocketDelegateProtocol {
        override fun URLSession(session: NSURLSession, webSocketTask: NSURLSessionWebSocketTask, didOpenWithProtocol: String?) {
            listener.onOpen(this@UrlSessionSocket)
            scope.launch { keepAlive() }
        }

        override fun URLSession(
            session: NSURLSession,
            webSocketTask: NSURLSessionWebSocketTask,
            didCloseWithCode: NSURLSessionWebSocketCloseCode,
            reason: NSData?,
        ) = finish(null, null)

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
            // Só a recusa interessa: depois de aberta, a resposta continua sendo a da abertura (101).
            val status = (task.response as? NSHTTPURLResponse)?.statusCode?.toInt()?.takeIf { it != 101 }
            finish(status, didCompleteWithError.toException())
        }
    }

    // Cada conexão tem a sua sessão, porque é ela que guarda quem recebe os eventos.
    private val session = NSURLSession.sessionWithConfiguration(
        NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
            // Vale também para o tempo parado, e os testes de vida chegam antes disso.
            timeoutIntervalForRequest = 3 * PING_MS / 1_000.0
        },
        events,
        null,
    )
    private val task = session.webSocketTaskWithRequest(request).apply { maximumMessageSize = MAX_MESSAGE }

    init {
        receive()
        task.resume()
    }

    private fun receive() {
        task.receiveMessageWithCompletionHandler { message, error ->
            if (error != null) {
                // O motivo chega em seguida, por didCompleteWithError.
                task.cancel()
            } else {
                message?.string?.let(listener::onMessage)
                receive()
            }
        }
    }

    /** Uma conexão pode morrer sem avisar: quem não responde até o próximo teste caiu. */
    private suspend fun keepAlive() {
        while (true) {
            delay(PING_MS)
            val answered = MutableStateFlow(false)
            task.sendPingWithPongReceiveHandler { error -> if (error == null) answered.value = true }
            delay(PING_MS)
            if (!answered.value) {
                finish(null, IOException("a conexão parou de responder"))
                return
            }
        }
    }

    override fun send(text: String): Boolean {
        if (over.value) return false
        task.sendMessage(NSURLSessionWebSocketMessage(text)) { error -> if (error != null) task.cancel() }
        return true
    }

    override fun close() = finish(null, null)

    private fun finish(status: Int?, cause: Throwable?) {
        if (!over.compareAndSet(expect = false, update = true)) return
        // A sessão segura quem recebe os eventos até ser encerrada.
        session.invalidateAndCancel()
        listener.onClosed(status, cause)
        scope.cancel()
    }

    private companion object {
        const val MAX_MESSAGE = 16L * 1024 * 1024
    }
}

/** Sem cookies nem cópias em disco do que o servidor respondeu. */
private fun configuration(timeoutMs: Long) = NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
    timeoutIntervalForResource = timeoutMs / 1_000.0
}

private fun request(url: String, headers: Map<String, String>): NSMutableURLRequest {
    val address = NSURL.URLWithString(url) ?: throw IOException("endereço inválido")
    return NSMutableURLRequest.requestWithURL(address).apply {
        headers.forEach { (name, value) -> setValue(value, forHTTPHeaderField = name) }
    }
}

private fun NSError?.toException() = IOException(this?.localizedDescription ?: "a conexão terminou")
