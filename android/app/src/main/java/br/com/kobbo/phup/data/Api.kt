package br.com.kobbo.phup.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy
import okhttp3.Call as HttpCall
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

@Serializable
data class UserDto(val id: String, val username: String? = null, val name: String? = null)

@Serializable
data class LoginDto(val token: String, val user: UserDto)

@Serializable
data class MessageDto(
    val id: Long,
    val chatId: String,
    val senderId: String,
    val clientId: String,
    val text: String,
    val sentAt: Long,
)

@Serializable
data class ChatDto(
    val id: String,
    val peer: UserDto,
    val lastMessage: MessageDto? = null,
    val unread: Int,
    val readId: Long,
    val peerDeliveredId: Long,
    val peerReadId: Long,
)

@Serializable
sealed interface EventDto {
    @Serializable
    @SerialName("message")
    data class Message(val message: MessageDto) : EventDto

    @Serializable
    @SerialName("receipt")
    data class Receipt(val chatId: String, val userId: String, val deliveredId: Long, val readId: Long) : EventDto

    @Serializable
    @SerialName("typing")
    data class Typing(val chatId: String, val userId: String) : EventDto
}

/** Resposta de erro do servidor, com texto pronto para mostrar. */
class ApiException(val status: Int, override val message: String) : IOException(message)

/** Chamadas de uma conta já conectada. */
interface ChatApi {
    suspend fun chats(): List<ChatDto>
    suspend fun createChat(username: String): ChatDto
    suspend fun messages(chatId: String, after: Long? = null, before: Long? = null): List<MessageDto>
    suspend fun send(chatId: String, clientId: String, text: String): MessageDto
    suspend fun receipt(chatId: String, messageId: Long, read: Boolean)

    /** Fica conectado até a conexão cair. Os eventos esperam [onOpen] terminar e chegam um por vez. */
    suspend fun listen(onOpen: suspend () -> Unit, onEvent: suspend (EventDto) -> Unit)
    fun sendTyping(chatId: String)
}

const val PAGE_SIZE = 50

@OptIn(ExperimentalSerializationApi::class)
val ApiJson = Json {
    ignoreUnknownKeys = true
    namingStrategy = JsonNamingStrategy.SnakeCase
}

@Serializable
private class ErrorBody(val message: String)

@Serializable
private class CodeBody(val email: String)

@Serializable
private class VerifyBody(val email: String, val code: String, val device: String)

@Serializable
private class ProfileBody(val name: String, val username: String)

@Serializable
private class ChatBody(val username: String)

@Serializable
private class MessageBody(val clientId: String, val text: String)

@Serializable
private class ReceiptBody(val messageId: Long, val read: Boolean)

@Serializable
private class TypingCommand(val type: String, val chatId: String)

class HttpApi(private val baseUrl: String, private val client: OkHttpClient, private val token: String? = null) : ChatApi {

    @Volatile
    private var socket: WebSocket? = null

    fun withToken(token: String) = HttpApi(baseUrl, client, token)

    suspend fun requestCode(email: String) {
        call("POST", "/auth/code", encode(CodeBody(email)))
    }

    suspend fun verify(email: String, code: String, device: String): LoginDto =
        decode(call("POST", "/auth/verify", encode(VerifyBody(email, code, device))))

    suspend fun updateProfile(name: String, username: String): UserDto =
        decode(call("PUT", "/me", encode(ProfileBody(name, username))))

    suspend fun logout() {
        call("POST", "/auth/logout", "{}")
    }

    override suspend fun chats(): List<ChatDto> = decode(call("GET", "/chats"))

    override suspend fun createChat(username: String): ChatDto = decode(call("POST", "/chats", encode(ChatBody(username))))

    override suspend fun messages(chatId: String, after: Long?, before: Long?): List<MessageDto> {
        val query = after?.let { "?after=$it" } ?: before?.let { "?before=$it" } ?: ""
        return decode(call("GET", "/chats/$chatId/messages$query"))
    }

    override suspend fun send(chatId: String, clientId: String, text: String): MessageDto =
        decode(call("POST", "/chats/$chatId/messages", encode(MessageBody(clientId, text))))

    override suspend fun receipt(chatId: String, messageId: Long, read: Boolean) {
        call("POST", "/chats/$chatId/receipt", encode(ReceiptBody(messageId, read)))
    }

    override suspend fun listen(onOpen: suspend () -> Unit, onEvent: suspend (EventDto) -> Unit) {
        val frames = Channel<String?>(Channel.UNLIMITED) // null avisa que a conexão abriu
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                frames.trySend(null)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                frames.trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                frames.close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                frames.close(if (response?.code == 401) ApiException(401, "Sua sessão terminou.") else IOException(t))
            }
        }
        val opened = client.newWebSocket(request("/ws").build(), listener)
        socket = opened
        try {
            for (frame in frames) {
                if (frame == null) {
                    onOpen()
                } else {
                    val event = try {
                        ApiJson.decodeFromString<EventDto>(frame)
                    } catch (_: SerializationException) {
                        continue // evento de uma versão mais nova do servidor
                    }
                    onEvent(event)
                }
            }
        } finally {
            socket = null
            opened.cancel()
        }
    }

    override fun sendTyping(chatId: String) {
        socket?.send(encode(TypingCommand("typing", chatId)))
    }

    private fun request(path: String) = Request.Builder().url("$baseUrl/v1$path").apply {
        if (token != null) header("Authorization", "Bearer $token")
    }

    private suspend fun call(method: String, path: String, body: String? = null): String {
        val request = request(path).method(method, body?.toRequestBody(JSON_TYPE)).build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: HttpCall, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: HttpCall, response: Response) {
                    val result = runCatching {
                        response.use {
                            val text = it.body?.string().orEmpty()
                            if (!it.isSuccessful) throw ApiException(it.code, errorMessage(text))
                            text
                        }
                    }
                    result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
    }

    private fun errorMessage(body: String): String =
        runCatching { ApiJson.decodeFromString<ErrorBody>(body).message }.getOrDefault("O servidor não respondeu direito. Tente de novo.")

    private inline fun <reified T> encode(value: T) = ApiJson.encodeToString(value)

    private inline fun <reified T> decode(text: String): T = try {
        ApiJson.decodeFromString(text)
    } catch (e: SerializationException) {
        throw IOException(e)
    }

    companion object {
        private val JSON_TYPE = "application/json".toMediaType()

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .callTimeout(20, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
    }
}
