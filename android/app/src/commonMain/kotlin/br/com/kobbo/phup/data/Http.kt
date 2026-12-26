package br.com.kobbo.phup.data

class HttpReply(val status: Int, val body: ByteArray)

/** A rede de cada sistema: OkHttp no Android, NSURLSession no iPhone. */
interface Http {
    /**
     * Devolve qualquer resposta do servidor, mesmo de erro. Falha com [kotlinx.io.IOException] sem rede.
     * Com [slow], espera o tempo que um arquivo leva.
     */
    suspend fun execute(method: String, url: String, headers: Map<String, String>, body: ByteArray?, slow: Boolean = false): HttpReply

    /** Abre uma conexão que fica de pé. As respostas chegam em [listener]. */
    fun open(url: String, headers: Map<String, String>, listener: SocketListener): Socket
}

/** Para o que não é o servidor do Phup: nada nela diz de quem é a conta. */
expect val publicWeb: Http

interface Socket {
    /** `false` se a conexão já caiu. */
    fun send(text: String): Boolean
    fun close()
}

interface SocketListener {
    fun onOpen(socket: Socket)
    fun onMessage(text: String)

    /** Uma vez só. [status] é a resposta do servidor a quem ele não deixou entrar. */
    fun onClosed(status: Int?, cause: Throwable?)
}

/** Sem sinal de vida por este tempo, a conexão é testada. */
const val PING_MS = 25_000L
const val CALL_TIMEOUT_MS = 20_000L
const val FILE_TIMEOUT_MS = 5 * 60_000L
