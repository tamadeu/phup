package br.com.kobbo.phup.data

import java.io.File
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.ByteString.Companion.encodeUtf8

/** Uma foto pequena, já em JPEG. */
class SmallPicture(val jpeg: ByteArray, val width: Int, val height: Int)

/**
 * Abre a página como um navegador sem memória: sem cookies e sem dizer quem é a conta. Só fala HTTPS
 * e só com endereços públicos, para um link não alcançar o roteador ou outro aparelho da casa.
 */
class WebLinkReader(
    /** Onde ficam as fotos das prévias até a mensagem sair. */
    private val folder: File,
    private val shrink: (ByteArray) -> SmallPicture?,
    private val client: OkHttpClient = defaultClient(),
) : LinkReader {
    init {
        folder.deleteRecursively()
    }

    override suspend fun read(url: String): LinkPreview? = withContext(Dispatchers.IO) {
        try {
            url.toHttpUrlOrNull()?.let { visit(url, it) }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null // uma resposta malfeita
        }
    }

    private fun visit(url: String, address: HttpUrl): LinkPreview? = open(address) { response ->
        val body = response.body ?: return@open null
        val type = body.contentType()
        if (type?.type == "image") {
            val picture = shrink(readAll(response)) ?: return@open null
            return@open preview(url, siteOf(url), "", picture)
        }
        if (type != null && type.subtype != "html" && type.subtype != "xhtml+xml") return@open null
        val page = readPage(readHead(response)) ?: return@open null
        val picture = page.picture?.let { response.request.url.resolve(it) }?.let { at ->
            // Sem a foto, a prévia ainda vale.
            try {
                open(at) { shrink(readAll(it)) }
            } catch (_: IOException) {
                null
            }
        }
        preview(url, page.title, page.description, picture)
    }

    private fun preview(url: String, title: String, description: String, picture: SmallPicture?): LinkPreview {
        val file = picture?.let {
            folder.mkdirs()
            File(folder, UUID.randomUUID().toString()).apply { writeBytes(it.jpeg) }
        }
        return LinkPreview(url, title, description, file?.path, picture?.width ?: 0, picture?.height ?: 0)
    }

    /** Segue os desvios um por um, para conferir cada endereço. */
    private fun <T> open(from: HttpUrl, use: (Response) -> T?): T? {
        var address = from
        repeat(MAX_REDIRECTS) {
            val secure = if (address.isHttps) address else address.newBuilder().scheme("https").port(443).build()
            if (!isPublicName(secure.host)) return null
            val request = Request.Builder().url(secure)
                .header("User-Agent", "Mozilla/5.0 (compatible; Phup)")
                .header("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.5")
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) return use(response)
                if (!response.isRedirect) return null
                address = response.header("Location")?.let(secure::resolve) ?: return null
            }
        }
        return null
    }

    private fun readAll(response: Response): ByteArray {
        val source = response.body!!.source()
        if (source.request(MAX_PICTURE + 1)) throw IOException("foto grande demais")
        return source.readByteArray()
    }

    /** Só o começo da página, onde ficam as marcas. */
    private fun readHead(response: Response): String {
        val body = response.body!!
        val source = body.source()
        var size = 0L
        while (size < MAX_PAGE) {
            val more = source.request(size + CHUNK)
            val ended = source.buffer.indexOf(HEAD_END, (size - HEAD_END.size).coerceAtLeast(0)) >= 0
            size = source.buffer.size
            if (!more || ended) break
        }
        val bytes = source.buffer.readByteArray(minOf(size, MAX_PAGE))
        val charset = body.contentType()?.charset() ?: declaredCharset(bytes) ?: Charsets.UTF_8
        return String(bytes, charset)
    }

    private fun declaredCharset(bytes: ByteArray): Charset? {
        val start = String(bytes, 0, minOf(bytes.size, 2_048), Charsets.ISO_8859_1)
        val name = Regex("charset=[\"']?([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE).find(start)?.groupValues?.get(1) ?: return null
        return runCatching { Charset.forName(name) }.getOrNull()
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        private const val MAX_PAGE = 1_500_000L
        private const val MAX_PICTURE = 5_000_000L
        private const val CHUNK = 64 * 1024L
        private val HEAD_END = "</head>".encodeUtf8()

        private fun defaultClient() = OkHttpClient.Builder()
            .callTimeout(8, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(PublicDns)
            .build()
    }
}

/** Recusa nomes que apontam para dentro da rede da pessoa. */
object PublicDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        Dns.SYSTEM.lookup(hostname).filter(::isPublic).ifEmpty { throw UnknownHostException("$hostname não é público") }

    fun isPublic(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address
        val first = bytes[0].toInt() and 0xFF
        // As redes privadas do IPv6 e as que as operadoras dividem entre clientes.
        return if (address is Inet6Address) first and 0xFE != 0xFC else first != 0 && !(first == 100 && (bytes[1].toInt() and 0xC0) == 64)
    }
}
