package br.com.kobbo.phup.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

const val MAX_STICKER = 1_500_000L

fun aspectOf(width: Int, height: Int) = if (width > 0 && height > 0) width.toFloat() / height else 1f

/** Um GIF da busca. A mensagem cifrada leva só o endereço, e cada aparelho o carrega do Klipy, como ele exige. */
@Serializable
data class RemoteGif(val url: String, val width: Int = 0, val height: Int = 0, /** Menor, para a lista da busca. */ val preview: String = "") {
    val aspect get() = aspectOf(width, height)

    /** Outro endereço serviria para descobrir o IP de quem abre a conversa. */
    val isValid get() = isKlipy(url)
}

// Só os sinais que não mudam o significado do endereço: assim nenhum leitor entende outro destino.
private val KLIPY = Regex("https://static\\d*\\.klipy\\.com/[A-Za-z0-9._~/%-]*(\\?[A-Za-z0-9._~/%&=-]*)?")

fun isKlipy(url: String): Boolean = url.length < 500 && KLIPY.matches(url)

/** A busca de GIFs. */
interface GifSearch {
    class Page(val gifs: List<RemoteGif>, val more: Boolean)

    /** Sem [query], os que estão em alta. Falha com [kotlinx.io.IOException] sem rede. */
    suspend fun find(query: String, page: Int): Page
}

/** Stickers criados aqui ou guardados de uma conversa, do último usado para o mais antigo. */
interface StickerBox {
    /** Caminhos neste aparelho. */
    val all: StateFlow<List<String>>

    /** Guardar o mesmo de novo só o traz para a frente. `false` se não deu. */
    suspend fun keep(path: String): Boolean
    suspend fun remove(path: String)
}

object NoStickers : StickerBox {
    override val all = MutableStateFlow(emptyList<String>())
    override suspend fun keep(path: String) = false
    override suspend fun remove(path: String) = Unit
}

class StickerFolder(private val folder: LocalFile) : StickerBox {
    private val _all = MutableStateFlow(list())
    override val all = _all.asStateFlow()

    private fun list() = folder.list().filter { it.name.length == 64 }.sortedByDescending { it.changedAt }.map { it.path }

    /** O nome é o resumo do conteúdo: guardar o mesmo de novo só o traz para a frente. */
    override suspend fun keep(path: String): Boolean = withContext(diskDispatcher) {
        val source = LocalFile(path)
        if (source.length() !in 1..MAX_STICKER) return@withContext false
        try {
            val bytes = source.readBytes()
            folder.makeFolders()
            val target = LocalFile(folder, Crypto.sha256(bytes).toHexString())
            if (!target.exists()) {
                val temporary = LocalFile(folder, "novo")
                temporary.writeBytes(bytes)
                if (!temporary.moveTo(target)) return@withContext false
            }
            target.changedAt = nowMillis()
            _all.value = list()
            true
        } catch (_: IOException) {
            false // sem espaço
        }
    }

    override suspend fun remove(path: String): Unit = withContext(diskDispatcher) {
        LocalFile(path).delete()
        _all.value = list()
    }
}

/** Fala direto com o Klipy, sem dizer quem é a conta. */
class KlipySearch(private val base: String, private val key: String) : GifSearch {
    override suspend fun find(query: String, page: Int): GifSearch.Page {
        val search = query.trim().take(100)
        val url = "$base/$key/gifs/${if (search.isEmpty()) "trending" else "search"}" +
            "?page=$page&per_page=24&locale=br&content_filter=high" + (if (search.isEmpty()) "" else "&q=${escaped(search)}")
        val reply = publicWeb.execute("GET", url, emptyMap(), null)
        if (reply.status !in 200..299) throw IOException("busca de GIFs: ${reply.status}")
        return parse(reply.body.decodeToString())
    }

    companion object {
        /** Um texto qualquer dentro de um endereço. */
        fun escaped(text: String) = text.encodeToByteArray().joinToString("") { byte ->
            val sign = byte.toInt().toChar()
            if (byte >= 0 && (sign in 'a'..'z' || sign in 'A'..'Z' || sign in '0'..'9' || sign in "-._~")) {
                "$sign"
            } else {
                "%" + byte.toHexString(HexFormat.UpperCase)
            }
        }

        fun parse(text: String): GifSearch.Page {
            val data = try {
                ApiJson.parseToJsonElement(text)["data"]
            } catch (e: IllegalArgumentException) {
                throw IOException("resposta inesperada", e)
            }
            val gifs = (data["data"] as? JsonArray).orEmpty().mapNotNull { item ->
                val file = item["file"]
                val full = pick(file, listOf("md", "hd", "sm")) ?: return@mapNotNull null
                val small = pick(file, listOf("sm", "xs", "md")) ?: full
                RemoteGif(full.first, full.second, full.third, small.first).takeIf { it.isValid && isKlipy(it.preview) }
            }
            return GifSearch.Page(gifs.distinctBy { it.url }, (data["has_next"] as? JsonPrimitive)?.booleanOrNull == true)
        }

        /** WebP pesa bem menos que GIF. */
        private fun pick(file: JsonElement?, sizes: List<String>): Triple<String, Int, Int>? {
            for (size in sizes) {
                for (format in listOf("webp", "gif")) {
                    val item = file[size][format]
                    val url = (item["url"] as? JsonPrimitive)?.contentOrNull ?: continue
                    return Triple(url, (item["width"] as? JsonPrimitive)?.intOrNull ?: 0, (item["height"] as? JsonPrimitive)?.intOrNull ?: 0)
                }
            }
            return null
        }

        private operator fun JsonElement?.get(name: String): JsonElement? = (this as? JsonObject)?.get(name)
    }
}
