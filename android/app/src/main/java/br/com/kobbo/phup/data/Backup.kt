package br.com.kobbo.phup.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.SecureRandom
import java.text.Normalizer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.Serializable
import uniffi.phup_crypto.deriveBackupKey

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

/** O que este aparelho guarda para repetir o backup sem pedir a senha. */
@Serializable
class StoredBackup(
    val key: Base64Bytes? = null,
    /** Começo do arquivo, com a [key] trancada pela senha. */
    val header: Base64Bytes? = null,
    val savedAt: Long = 0,
    /** A pessoa já respondeu se quer restaurar, ou não havia o que restaurar. */
    val decided: Boolean = false,
)

@Serializable
class BackupContent(
    val createdAt: Long,
    val chats: List<BackupChat>,
    val photos: Map<String, BackupPhoto> = emptyMap(),
    val lists: List<ChatList> = emptyList(),
)

@Serializable
class BackupChat(val chat: StoredChat, val messages: List<BackupMessage>)

@Serializable
class BackupPhoto(val at: Long, val jpeg: Base64Bytes)

/** Fotos e áudios não entram: fica só a marca de que existiram. */
@Serializable
class BackupMessage(
    val key: String,
    val kind: String,
    val mine: Boolean,
    val text: String,
    val sentAt: Long,
    val serverId: Long? = null,
    val failed: Boolean = false,
    val author: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val waveform: List<Int> = emptyList(),
    val reply: StoredReply? = null,
    val reactions: Map<String, String> = emptyMap(),
    val name: String = "",
    val size: Long = 0,
) {
    fun toStored(): StoredMessage? {
        val kind = Kind.entries.find { it.name == kind } ?: return null
        val file = if (kind == Kind.Photo || kind == Kind.Audio || kind == Kind.File || kind == Kind.Sticker || (kind == Kind.Gif && text.isEmpty())) {
            StoredFile("", "", width, height, durationMs, waveform, uploaded = true, gone = true, name = name, size = size)
        } else {
            null
        }
        // O aparelho novo não passa a mostrar onde está sem a pessoa pedir.
        val place = if (kind == Kind.Location && mine) runCatching { ApiJson.decodeFromString<StoredPlace>(text) }.getOrNull() else null
        val text = place?.let { ApiJson.encodeToString(it.copy(ended = it.until > 0)) } ?: text
        // Não dá para saber se o que estava na fila saiu depois do backup; a pessoa decide se manda de novo.
        return StoredMessage(
            key, kind, mine, text, sentAt, serverId, failed || (mine && serverId == null),
            file = file, author = author, reply = reply, reactions = reactions,
        )
    }
}

fun StoredChat.toBackup() = BackupChat(
    copy(
        groups = emptyMap(), candidate = null, needsGroup = true, broken = false, sentInGroup = 0,
        photoSent = emptyMap(), groupPhotoSent = emptyMap(),
    ),
    messages.filter { !it.kind.isSilent || it.kind == Kind.Hidden }.map {
        BackupMessage(
            it.key, it.kind.name, it.mine, it.text, it.sentAt, it.serverId, it.failed, it.author,
            it.file?.width ?: 0, it.file?.height ?: 0, it.file?.durationMs ?: 0, it.file?.waveform.orEmpty(),
            it.reply, it.reactions, it.file?.name.orEmpty(), it.file?.size ?: 0,
        )
    },
)

/**
 * Formato do arquivo: `PHB1`, sal, chave do backup trancada pela senha e, por fim, o conteúdo
 * trancado pela chave. A chave não muda com a senha, e os dois lados ficam presos à conta.
 */
object BackupFile {
    private val MAGIC = "PHB1".toByteArray()
    private const val SALT = 16
    private const val HEADER = 4 + SALT + 12 + 32 + 16
    const val MAX_SIZE = 20 * 1024 * 1024

    fun lock(key: ByteArray, password: String, userId: String): ByteArray {
        val salt = ByteArray(SALT).also(SecureRandom()::nextBytes)
        return MAGIC + salt + FileCipher.seal(key, derive(password, salt), "backup-chave/$userId")
    }

    /** `null` se a senha não é a certa. */
    fun unlock(file: ByteArray, password: String, userId: String): ByteArray? {
        if (file.size <= HEADER || !file.copyOf(4).contentEquals(MAGIC)) {
            throw IOException("backup de uma versão desconhecida")
        }
        val salt = file.copyOfRange(4, 4 + SALT)
        return FileCipher.open(file.copyOfRange(4 + SALT, HEADER), derive(password, salt), "backup-chave/$userId")
    }

    fun header(file: ByteArray) = file.copyOf(HEADER)

    fun seal(header: ByteArray, key: ByteArray, userId: String, content: BackupContent): ByteArray {
        val packed = ByteArrayOutputStream()
        GZIPOutputStream(packed).use { it.write(ApiJson.encodeToString(content).toByteArray()) }
        return header + FileCipher.seal(packed.toByteArray(), key, "backup/$userId")
    }

    /** `null` se o conteúdo foi alterado. */
    fun open(file: ByteArray, key: ByteArray, userId: String): BackupContent? {
        val packed = FileCipher.open(file.copyOfRange(HEADER, file.size), key, "backup/$userId") ?: return null
        val json = GZIPInputStream(packed.inputStream()).use { it.readBytes() }.decodeToString()
        return ApiJson.decodeFromString(json)
    }

    // Teclados diferentes podem escrever a mesma letra acentuada de formas diferentes.
    private fun derive(password: String, salt: ByteArray) =
        deriveBackupKey(Normalizer.normalize(password, Normalizer.Form.NFKC), salt)
}

/** O que falta para a senha aguentar alguém tentando adivinhar. `null` se está boa. */
fun backupPasswordProblem(password: String): String? = when {
    password.length < 10 -> "Use pelo menos 10 caracteres."
    password.toSet().size < 5 -> "Use mais letras diferentes."
    password.all { it.isDigit() } -> "Misture letras: só números é fácil de adivinhar."
    else -> null
}
