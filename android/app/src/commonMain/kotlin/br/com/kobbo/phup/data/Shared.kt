package br.com.kobbo.phup.data

import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.io.IOException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy

/** O que o aparelho guarda sem pressa: preferências pequenas, em texto. */
interface LocalStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
}

@OptIn(ExperimentalTime::class)
fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

/** Na hora deste aparelho. */
@OptIn(ExperimentalTime::class)
fun localTime(millis: Long): LocalDateTime = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault())

@OptIn(ExperimentalTime::class)
fun LocalDateTime.toMillis(): Long = toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

/** "05/09". */
fun LocalDate.shortDate(): String = "${day.toString().padStart(2, '0')}/${month.number.toString().padStart(2, '0')}"

/** "09:05", na hora deste aparelho. */
fun clockTime(millis: Long): String =
    localTime(millis).let { "${it.hour.toString().padStart(2, '0')}:${it.minute.toString().padStart(2, '0')}" }

@OptIn(ExperimentalSerializationApi::class)
val ApiJson = Json {
    ignoreUnknownKeys = true
    namingStrategy = JsonNamingStrategy.SnakeCase
}

/** Resposta de erro do servidor, com texto pronto para mostrar. */
class ApiException(val status: Int, val code: String, override val message: String) : IOException(message)

@Serializable
data class UserDto(val id: String, val username: String? = null, val name: String? = null)

/** Bytes em base64 dentro do JSON. */
object Base64Serializer : KSerializer<ByteArray> {
    override val descriptor = PrimitiveSerialDescriptor("Base64", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: ByteArray) = encoder.encodeString(Base64.encode(value))
    override fun deserialize(decoder: Decoder): ByteArray = Base64.decode(decoder.decodeString())
}
typealias Base64Bytes = @Serializable(Base64Serializer::class) ByteArray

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

/** Credencial temporária do serviço que liga os aparelhos quando eles não se alcançam direto. */
@Serializable
class RelayDto(val urls: List<String>, val username: String, val password: String)

/** O que a tela mostra sobre o backup. */
data class BackupStatus(
    val enabled: Boolean = false,
    /** Quando este aparelho salvou pela última vez. */
    val savedAt: Long = 0,
    /** Há no servidor uma cópia que este aparelho ainda não abriu. */
    val remoteAt: Long? = null,
    /** Aparelho novo com uma cópia esperando: vale perguntar se a pessoa quer restaurar. */
    val offer: Boolean = false,
)
