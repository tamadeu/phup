package br.com.kobbo.phup.data

import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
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
data class LoginDto(val token: String, val deviceId: String, val user: UserDto)

/** Bytes em base64 dentro do JSON. */
object Base64Serializer : KSerializer<ByteArray> {
    override val descriptor = PrimitiveSerialDescriptor("Base64", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: ByteArray) = encoder.encodeString(Base64.getEncoder().encodeToString(value))
    override fun deserialize(decoder: Decoder): ByteArray = Base64.getDecoder().decode(decoder.decodeString())
}
typealias Base64Bytes = @Serializable(Base64Serializer::class) ByteArray

/** Um item cifrado da fila: convite para um grupo novo (`welcome`) ou mensagem (`message`). */
@Serializable
class EnvelopeDto(
    val id: Long,
    val chatId: String,
    val senderId: String,
    val clientId: String,
    val kind: String,
    val generation: Int,
    val payload: Base64Bytes,
    val sentAt: Long,
)

@Serializable
data class MemberDto(
    val id: String,
    val username: String? = null,
    val name: String? = null,
    val admin: Boolean = false,
    val deliveredId: Long = 0,
    /** O aparelho atual da pessoa não consegue abrir nada até aqui. */
    val skippedId: Long = 0,
    /** Último envelope da conversa quando ela entrou. */
    val joinedId: Long = 0,
)

@Serializable
data class ChatDto(
    val id: String,
    val group: Boolean,
    /** Todas as pessoas, inclusive a dona desta conta. */
    val members: List<MemberDto>,
    val lastId: Long,
    val generation: Int,
    val ready: Boolean,
    /** Até onde todas as outras pessoas já receberam e leram. */
    val peerDeliveredId: Long,
    val peerReadId: Long,
)

@Serializable
class PackageDto(val userId: String, val keyPackage: Base64Bytes)

@Serializable
class ClaimDto(val generation: Int, val members: List<PackageDto>)

@Serializable
class BackupInfoDto(val size: Int, val savedAt: Long)

/** Credencial temporária do serviço que liga os aparelhos quando eles não se alcançam direto. */
@Serializable
class RelayDto(val urls: List<String>, val username: String, val password: String)

@Serializable
class PositionDto(val id: String, val chatId: String, val payload: Base64Bytes)

@Serializable
private class PositionBody(val payload: Base64Bytes, val seconds: Long)

@Serializable
class GifKeyDto(val url: String, val key: String)

@Serializable
class SentDto(val id: Long, val sentAt: Long)

@Serializable
sealed interface EventDto {
    @Serializable
    @SerialName("envelope")
    class Envelope(val envelope: EnvelopeDto) : EventDto

    @Serializable
    @SerialName("receipt")
    data class Receipt(val chatId: String, val deliveredId: Long, val readId: Long) : EventDto

    @Serializable
    @SerialName("typing")
    data class Typing(val chatId: String, val userId: String) : EventDto

    /** Alguém que mostra onde está se moveu. */
    @Serializable
    @SerialName("position")
    class Position(val id: String, val chatId: String, val payload: Base64Bytes) : EventDto

    /** Alguém entrou, saiu ou passou a administrar o grupo. */
    @Serializable
    @SerialName("members")
    data class Members(val chatId: String) : EventDto

    /** Mudou algo na idade, no guardião ou nos pedidos que ele aprova. */
    @Serializable
    @SerialName("guardian")
    data object Guardian : EventDto
}

/** Resposta de erro do servidor, com texto pronto para mostrar. */
class ApiException(val status: Int, val code: String, override val message: String) : IOException(message)

/** Chamadas de uma conta já conectada. */
interface ChatApi {
    suspend fun remainingKeys(): Int
    suspend fun registerPush(token: String)
    suspend fun uploadKeys(keyPackages: List<ByteArray>, lastResort: ByteArray)
    suspend fun chats(): List<ChatDto>
    suspend fun createChat(username: String): ChatDto
    suspend fun claim(chatId: String): ClaimDto

    /** Repetir com o mesmo [id] não cria outro grupo. */
    suspend fun createGroup(id: String, usernames: List<String>): ChatDto
    suspend fun addMembers(chatId: String, usernames: List<String>): ChatDto
    suspend fun removeMember(chatId: String, userId: String)
    suspend fun makeAdmin(chatId: String, userId: String)
    suspend fun openGroup(chatId: String, group: Candidate)
    suspend fun envelopes(chatId: String, after: Long): List<EnvelopeDto>
    /** Com [silent], o servidor não acorda o aparelho de quem recebe. */
    suspend fun send(chatId: String, clientId: String, generation: Int, payload: ByteArray, silent: Boolean): SentDto
    suspend fun uploadFile(chatId: String, fileId: String, data: ByteArray)
    suspend fun downloadFile(chatId: String, fileId: String): ByteArray
    suspend fun deleteFile(chatId: String, fileId: String)

    /** Só a última posição fica no servidor, por [seconds]. */
    suspend fun updatePosition(chatId: String, id: String, payload: ByteArray, seconds: Long)
    suspend fun positions(): List<PositionDto>

    /** `null` se a busca de GIFs não está ligada. */
    suspend fun gifKey(): GifKeyDto?
    suspend fun receipt(chatId: String, messageId: Long, read: Boolean)

    suspend fun uploadMoment(id: String, data: ByteArray)

    /** `null` se já venceu ou foi apagado. */
    suspend fun downloadMoment(id: String): ByteArray?
    suspend fun deleteMoment(id: String)

    /** `null` se a conta não tem backup. */
    suspend fun backupInfo(): BackupInfoDto?
    suspend fun saveBackup(data: ByteArray): BackupInfoDto
    suspend fun loadBackup(): ByteArray?
    suspend fun deleteBackup()
    suspend fun relay(): RelayDto

    /** Quem eu bloqueei. */
    suspend fun blocks(): List<UserDto>
    suspend fun block(userId: String)
    suspend fun unblock(userId: String)
    suspend fun report(report: ReportBody)

    /** Fica conectado até a conexão cair. Os eventos esperam [onOpen] terminar e chegam um por vez. */
    suspend fun listen(onOpen: suspend () -> Unit, onEvent: suspend (EventDto) -> Unit)
    fun sendTyping(chatId: String)
}

const val PAGE_SIZE = 50

/** Versão dos termos que a tela de entrada pede para aceitar. */
private const val TERMS = "2026-12-26"

@OptIn(ExperimentalSerializationApi::class)
val ApiJson = Json {
    ignoreUnknownKeys = true
    namingStrategy = JsonNamingStrategy.SnakeCase
}

@Serializable
private class ErrorBody(val code: String, val message: String)

@Serializable
private class CodeBody(val email: String)

@Serializable
private class VerifyBody(val email: String, val code: String, val device: String, val terms: String)

@Serializable
class ReportBody(val userId: String, val chatId: String, val reason: ReportReason, val details: String, val messages: List<ReportedMessage>)

@Serializable
class ReportedMessage(val text: String, val sentAt: Long)

@Serializable
private class DocumentBody(val front: Base64Bytes, val back: Base64Bytes? = null)

@Serializable
private class WardBody(val code: String, val responsible: Boolean)

@Serializable
private class DecisionBody(val approved: Boolean)

@Serializable
private class ProfileBody(val name: String, val username: String)

@Serializable
private class ChatBody(val username: String)

@Serializable
private class MembersBody(val usernames: List<String>)

@Serializable
private class MessageBody(val clientId: String, val generation: Int, val payload: Base64Bytes, val silent: Boolean)

@Serializable
private class GroupBody(val clientId: String, val generation: Int, val welcome: Base64Bytes)

@Serializable
private class KeysBody(val keyPackages: List<Base64Bytes>, val lastResort: Base64Bytes)

@Serializable
private class PushBody(val token: String)

@Serializable
private class RemainingDto(val remaining: Int)

@Serializable
private class ReceiptBody(val messageId: Long, val read: Boolean)

@Serializable
private class TypingCommand(val type: String, val chatId: String)

@Serializable
private class SendCommand(
    val type: String,
    val requestId: Long,
    val chatId: String,
    val clientId: String,
    val generation: Int,
    val payload: Base64Bytes,
    val silent: Boolean,
)

/** Com [id], o servidor aceitou; sem ele, recusou. */
@Serializable
private class SendReply(
    val requestId: Long,
    val id: Long? = null,
    val sentAt: Long = 0,
    val status: Int = 500,
    val code: String = "",
    val message: String = "",
)

private class SocketClosed : IOException()

class HttpApi(private val baseUrl: String, private val client: OkHttpClient, private val token: String? = null) : ChatApi, GuardianApi {

    /** Fotos e áudios levam mais tempo que o resto em redes lentas. */
    private val files = client.newBuilder().callTimeout(5, TimeUnit.MINUTES).build()

    /** Só enquanto a conexão está aberta. */
    @Volatile
    private var socket: WebSocket? = null

    /** Envios pela conexão aberta que esperam resposta. */
    private val waiting = ConcurrentHashMap<Long, CompletableDeferred<SentDto>>()
    private val nextRequest = AtomicLong()

    fun withToken(token: String) = HttpApi(baseUrl, client, token)

    suspend fun requestCode(email: String) {
        call("POST", "/auth/code", encode(CodeBody(email)))
    }

    suspend fun verify(email: String, code: String, device: String): LoginDto =
        decode(call("POST", "/auth/verify", encode(VerifyBody(email, code, device, TERMS))))

    suspend fun updateProfile(name: String, username: String): UserDto =
        decode(call("PUT", "/me", encode(ProfileBody(name, username))))

    suspend fun logout() {
        call("POST", "/auth/logout", "{}")
    }

    suspend fun deleteAccount() {
        call("DELETE", "/account")
    }

    override suspend fun blocks(): List<UserDto> = decode(call("GET", "/blocks"))

    override suspend fun block(userId: String) {
        call("PUT", "/blocks/$userId", "{}")
    }

    override suspend fun unblock(userId: String) {
        call("DELETE", "/blocks/$userId")
    }

    override suspend fun report(report: ReportBody) {
        call("POST", "/reports", encode(report))
    }

    override suspend fun chats(): List<ChatDto> = decode(call("GET", "/chats?groups=true"))

    override suspend fun createChat(username: String): ChatDto = decode(call("POST", "/chats", encode(ChatBody(username))))

    override suspend fun remainingKeys(): Int = decode<RemainingDto>(call("GET", "/keys")).remaining

    override suspend fun registerPush(token: String) {
        call("PUT", "/push", encode(PushBody(token)))
    }

    override suspend fun uploadKeys(keyPackages: List<ByteArray>, lastResort: ByteArray) {
        call("PUT", "/keys", encode(KeysBody(keyPackages, lastResort)))
    }

    override suspend fun claim(chatId: String): ClaimDto = decode(call("POST", "/chats/$chatId/claim", "{}"))

    override suspend fun createGroup(id: String, usernames: List<String>): ChatDto =
        decode(call("PUT", "/groups/$id", encode(MembersBody(usernames))))

    override suspend fun addMembers(chatId: String, usernames: List<String>): ChatDto =
        decode(call("POST", "/groups/$chatId/members", encode(MembersBody(usernames))))

    override suspend fun removeMember(chatId: String, userId: String) {
        call("DELETE", "/groups/$chatId/members/$userId")
    }

    override suspend fun makeAdmin(chatId: String, userId: String) {
        call("PUT", "/groups/$chatId/members/$userId/admin", "{}")
    }

    override suspend fun openGroup(chatId: String, group: Candidate) {
        call("POST", "/chats/$chatId/group", encode(GroupBody(group.clientId, group.generation, group.welcome)))
    }

    override suspend fun envelopes(chatId: String, after: Long): List<EnvelopeDto> =
        decode(call("GET", "/chats/$chatId/messages?after=$after"))

    /**
     * Vai pela conexão que já está aberta: um pedido HTTP depois de um tempo parado precisa refazer a
     * conexão segura, o que passa de um segundo em redes lentas. Sem resposta, repete por HTTP; o
     * id é o mesmo, então a mensagem não duplica.
     */
    override suspend fun send(chatId: String, clientId: String, generation: Int, payload: ByteArray, silent: Boolean): SentDto =
        sendBySocket(SendCommand("send", nextRequest.incrementAndGet(), chatId, clientId, generation, payload, silent))
            ?: sendByHttp(chatId, clientId, generation, payload, silent)

    private suspend fun sendBySocket(command: SendCommand): SentDto? {
        val open = socket ?: return null
        val answer = CompletableDeferred<SentDto>()
        waiting[command.requestId] = answer
        return try {
            if (open.send(encode(command))) withTimeoutOrNull(SOCKET_WAIT) { answer.await() } else null
        } catch (_: SocketClosed) {
            null
        } finally {
            waiting -= command.requestId
        }
    }

    /** `true` se era a resposta de um envio. Ela não pode esperar na fila dos eventos, que fazem pedidos. */
    private fun answer(text: String): Boolean {
        if (!text.startsWith("{\"type\":\"sent\"") && !text.startsWith("{\"type\":\"refused\"")) return false
        val reply = try {
            ApiJson.decodeFromString<SendReply>(text)
        } catch (_: IllegalArgumentException) {
            return true
        }
        val request = waiting[reply.requestId] ?: return true
        if (reply.id != null) {
            request.complete(SentDto(reply.id, reply.sentAt))
        } else {
            request.completeExceptionally(ApiException(reply.status, reply.code, reply.message))
        }
        return true
    }

    private suspend fun sendByHttp(chatId: String, clientId: String, generation: Int, payload: ByteArray, silent: Boolean): SentDto =
        decode(call("POST", "/chats/$chatId/messages", encode(MessageBody(clientId, generation, payload, silent))))

    override suspend fun uploadFile(chatId: String, fileId: String, data: ByteArray) {
        execute(files, request("/chats/$chatId/files/$fileId").put(data.toRequestBody(BINARY_TYPE)).build())
    }

    override suspend fun downloadFile(chatId: String, fileId: String): ByteArray =
        execute(files, request("/chats/$chatId/files/$fileId").build())

    override suspend fun deleteFile(chatId: String, fileId: String) {
        call("DELETE", "/chats/$chatId/files/$fileId")
    }

    override suspend fun updatePosition(chatId: String, id: String, payload: ByteArray, seconds: Long) {
        call("PUT", "/chats/$chatId/positions/$id", encode(PositionBody(payload, seconds)))
    }

    override suspend fun positions(): List<PositionDto> = decode(call("GET", "/positions"))

    override suspend fun gifKey(): GifKeyDto? = orNull { decode(call("GET", "/gifs")) }

    override suspend fun receipt(chatId: String, messageId: Long, read: Boolean) {
        call("POST", "/chats/$chatId/receipt", encode(ReceiptBody(messageId, read)))
    }

    override suspend fun uploadMoment(id: String, data: ByteArray) {
        execute(files, request("/moments/$id").put(data.toRequestBody(BINARY_TYPE)).build())
    }

    override suspend fun downloadMoment(id: String): ByteArray? = orNull { execute(files, request("/moments/$id").build()) }

    override suspend fun deleteMoment(id: String) {
        call("DELETE", "/moments/$id")
    }

    override suspend fun backupInfo(): BackupInfoDto? = orNull { decode(call("GET", "/backup/info")) }

    override suspend fun saveBackup(data: ByteArray): BackupInfoDto =
        decode(execute(files, request("/backup").put(data.toRequestBody(BINARY_TYPE)).build()).decodeToString())

    override suspend fun loadBackup(): ByteArray? = orNull { execute(files, request("/backup").build()) }

    override suspend fun deleteBackup() {
        call("DELETE", "/backup")
    }

    override suspend fun relay(): RelayDto = decode(call("GET", "/calls/relay"))

    override suspend fun guardian(): GuardianStatusDto = decode(call("GET", "/guardian"))

    /** A leitura demora, então espera tanto quanto um arquivo. */
    override suspend fun sendDocument(front: ByteArray, back: ByteArray?) {
        execute(files, request("/age").post(encode(DocumentBody(front, back)).toRequestBody(JSON_TYPE)).build())
    }

    override suspend fun guardianCode(): GuardianCodeDto = decode(call("POST", "/guardian/code", "{}"))

    override suspend fun leaveGuardian() {
        call("DELETE", "/guardian")
    }

    override suspend fun wards(): List<WardDto> = decode(call("GET", "/wards"))

    override suspend fun addWard(code: String) {
        call("POST", "/wards", encode(WardBody(code, responsible = true)))
    }

    override suspend fun removeWard(id: String) {
        call("DELETE", "/wards/$id")
    }

    override suspend fun approvals(wardId: String): List<ApprovalDto> = decode(call("GET", "/wards/$wardId"))

    override suspend fun decide(wardId: String, approvalId: String, approved: Boolean) {
        call("PUT", "/wards/$wardId/approvals/$approvalId", encode(DecisionBody(approved)))
    }

    private inline fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    override suspend fun listen(onOpen: suspend () -> Unit, onEvent: suspend (EventDto) -> Unit) {
        val frames = Channel<String?>(Channel.UNLIMITED) // null avisa que a conexão abriu
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket = webSocket
                frames.trySend(null)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!answer(text)) frames.trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                closed()
                webSocket.close(1000, null)
                frames.close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                closed()
                frames.close(if (response?.code == 401) ApiException(401, "unauthorized", "Sua sessão terminou.") else IOException(t))
            }
        }
        val opened = client.newWebSocket(request("/ws").build(), listener)
        try {
            for (frame in frames) {
                if (frame == null) {
                    onOpen()
                } else {
                    val event = try {
                        ApiJson.decodeFromString<EventDto>(frame)
                    } catch (_: IllegalArgumentException) {
                        continue // evento de uma versão mais nova do servidor
                    }
                    onEvent(event)
                }
            }
        } finally {
            closed()
            opened.cancel()
        }
    }

    private fun closed() {
        socket = null
        waiting.values.forEach { it.completeExceptionally(SocketClosed()) }
    }

    override fun sendTyping(chatId: String) {
        socket?.send(encode(TypingCommand("typing", chatId)))
    }

    private fun request(path: String) = Request.Builder().url("$baseUrl/v1$path").apply {
        if (token != null) header("Authorization", "Bearer $token")
    }

    private suspend fun call(method: String, path: String, body: String? = null): String {
        val request = request(path).method(method, body?.toRequestBody(JSON_TYPE)).build()
        return execute(client, request).decodeToString()
    }

    private suspend fun execute(client: OkHttpClient, request: Request): ByteArray =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: HttpCall, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: HttpCall, response: Response) {
                    val result = runCatching {
                        response.use {
                            val bytes = it.body?.bytes() ?: ByteArray(0)
                            if (!it.isSuccessful) throw apiException(it.code, bytes.decodeToString())
                            bytes
                        }
                    }
                    result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }

    private fun apiException(status: Int, body: String): ApiException {
        val error = runCatching { ApiJson.decodeFromString<ErrorBody>(body) }.getOrNull()
        return ApiException(status, error?.code.orEmpty(), error?.message ?: "O servidor não respondeu direito. Tente de novo.")
    }

    private inline fun <reified T> encode(value: T) = ApiJson.encodeToString(value)

    private inline fun <reified T> decode(text: String): T = try {
        ApiJson.decodeFromString(text)
    } catch (e: IllegalArgumentException) { // JSON ou base64 inválido
        throw IOException(e)
    }

    companion object {
        private const val SOCKET_WAIT = 4_000L
        private val BINARY_TYPE = "application/octet-stream".toMediaType()
        private val JSON_TYPE = "application/json".toMediaType()

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .callTimeout(20, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
    }
}
