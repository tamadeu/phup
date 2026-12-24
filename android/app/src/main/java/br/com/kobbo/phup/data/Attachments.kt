package br.com.kobbo.phup.data

import java.util.UUID
import kotlinx.serialization.Serializable

/** O maior arquivo que o app envia. */
const val MAX_FILE = 100L * 1024 * 1024

/** Um arquivo sobe e desce em partes: uma falha de rede não faz recomeçar do zero. */
const val FILE_PART = 2 * 1024 * 1024

/** Até este tamanho, o arquivo baixa sozinho. Os maiores esperam um toque. */
const val MAX_AUTO_DOWNLOAD = 10L * 1024 * 1024

const val MAX_LIVE = 8 * 60 * 60 * 1_000L

fun partsOf(size: Long) = ((size + FILE_PART - 1) / FILE_PART).toInt().coerceAtLeast(1)

/** Cada parte tem um id próprio, que quem recebe calcula sozinho. */
fun StoredFile.partId(index: Int): String =
    if (index == 0) id else UUID.nameUUIDFromBytes("$id/$index".toByteArray()).toString()

/**
 * O nome é escolhido por quem envia. Aqui ele perde o que poderia virar caminho e os sinais
 * invisíveis que fazem "gpj.exe" aparecer ao contrário.
 */
fun safeFileName(name: String): String {
    val clean = name.substringAfterLast('/').substringAfterLast('\\')
        .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() || it in ":*?\"<>|" }
        .trim().trimStart('.')
    if (clean.isEmpty()) return "arquivo"
    if (clean.length <= MAX_NAME) return clean
    val extension = clean.substringAfterLast('.', "").take(10)
    return if (extension.isEmpty()) clean.take(MAX_NAME) else clean.take(MAX_NAME - extension.length - 1) + "." + extension
}

private const val MAX_NAME = 120

/** Só letras e números, para poder fazer parte do caminho no aparelho. */
fun fileExtension(name: String) = name.substringAfterLast('.', "").lowercase()
    .takeIf { it.length in 1..10 && it.all { letter -> letter in 'a'..'z' || letter in '0'..'9' } }.orEmpty()

fun formatSize(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes B"
    bytes < 1_000_000 -> "${(bytes + 500) / 1_000} KB"
    else -> "%.1f MB".format(java.util.Locale.forLanguageTag("pt-BR"), bytes / 1_000_000.0)
}

/** Um ponto no mapa, em graus, com a margem de erro em metros. */
@Serializable
data class Place(val latitude: Double, val longitude: Double, val accuracy: Float = 0f, val at: Long = 0) {
    val isValid
        get() = latitude in -90.0..90.0 && longitude in -180.0..180.0 && accuracy >= 0 && accuracy.isFinite()
}

/** O que a mensagem de localização guarda no aparelho. */
@Serializable
data class StoredPlace(
    val place: Place,
    /** Até quando ela se atualiza. Zero para um lugar parado. */
    val until: Long = 0,
    /** Onde as atualizações ficam no servidor, e a chave que as abre. */
    val id: String = "",
    val key: String = "",
    val ended: Boolean = false,
    /** Parei, mas o servidor ainda não sabe. */
    val untold: Boolean = false,
) {
    fun isLive(now: Long) = !ended && until > now
}

/** O que cada atualização leva cifrado. */
@Serializable
class PlaceUpdate(val place: Place, val ended: Boolean = false)

/** Uma localização que esta pessoa está mostrando agora. */
data class LiveShare(val chatId: String, val messageId: String, val until: Long)
