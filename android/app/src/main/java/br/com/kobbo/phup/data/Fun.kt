package br.com.kobbo.phup.data

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Fala direto com o Klipy, sem dizer quem é a conta. */
class KlipySearch(private val base: String, private val key: String) : GifSearch {
    override suspend fun find(query: String, page: Int): GifSearch.Page = withContext(Dispatchers.IO) {
        val url = "$base/$key/gifs/${if (query.isBlank()) "trending" else "search"}".toHttpUrl().newBuilder()
            .addQueryParameter("page", "$page")
            .addQueryParameter("per_page", "24")
            .addQueryParameter("locale", "br")
            .addQueryParameter("content_filter", "high")
            .apply { if (query.isNotBlank()) addQueryParameter("q", query.trim().take(100)) }
            .build()
        client.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw IOException("busca de GIFs: ${it.code}")
            parse(it.body!!.string())
        }
    }

    companion object {
        val client: OkHttpClient by lazy { OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build() }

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

class StickerFolder(private val folder: File) : StickerBox {
    private val _all = MutableStateFlow(list())
    override val all = _all.asStateFlow()

    private fun list() = folder.listFiles().orEmpty().filter { it.name.length == 64 }.sortedByDescending { it.lastModified() }.map { it.path }

    /** O nome é o resumo do conteúdo: guardar o mesmo de novo só o traz para a frente. */
    override suspend fun keep(path: String): Boolean = withContext(Dispatchers.IO) {
        val source = File(path)
        if (source.length() !in 1..MAX_STICKER) return@withContext false
        try {
            val bytes = source.readBytes()
            val name = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            folder.mkdirs()
            val target = File(folder, name)
            if (!target.exists()) {
                val temporary = File(folder, "novo")
                temporary.writeBytes(bytes)
                if (!temporary.renameTo(target)) return@withContext false
            }
            target.setLastModified(System.currentTimeMillis())
            _all.value = list()
            true
        } catch (_: IOException) {
            false // sem espaço
        }
    }

    override suspend fun remove(path: String): Unit = withContext(Dispatchers.IO) {
        File(path).delete()
        _all.value = list()
    }
}
