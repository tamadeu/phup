package br.com.kobbo.phup.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** A foto da prévia viaja dentro da mensagem, que o servidor limita a 24 KB. */
const val MAX_LINK_PICTURE = 12_000
const val MAX_LINK_TITLE = 160
const val MAX_LINK_DESCRIPTION = 240
private const val MAX_URL = 2_000

/** Um endereço no meio de um texto, de [start] até antes de [end]. */
data class Link(val start: Int, val end: Int, val url: String)

/** O que aparece de um endereço antes de abri-lo. */
data class LinkPreview(
    val url: String,
    val title: String,
    val description: String = "",
    /** Caminho da foto neste aparelho. */
    val picture: String? = null,
    val width: Int = 0,
    val height: Int = 0,
)

/** O que a mensagem guarda da prévia no aparelho. A foto fica em um arquivo ao lado. */
@Serializable
data class StoredLink(
    val url: String,
    val title: String,
    val description: String = "",
    val picture: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
)

/** Um endereço já mandado na conversa, para a lista de links. */
data class SharedLink(val message: Message, val url: String, val preview: LinkPreview?)

/** Do mais novo para o mais antigo. */
fun Chat.sharedLinks(): List<SharedLink> = messages.asReversed().flatMap { message ->
    val content = message.content
    val preview = (content as? Content.Text)?.link
    val text = when (content) {
        is Content.Text -> content.text
        is Content.Photo -> content.caption
        else -> ""
    }
    findLinks(text).distinctBy { it.url }.map { SharedLink(message, it.url, preview?.takeIf { shown -> shown.url == it.url }) }
}

/** O lugar para onde o endereço leva, como a pessoa o reconhece. */
fun siteOf(url: String): String = hostOf(url.substringAfter("://")).lowercase().removePrefix("www.")

// Sem "https://" na frente, só estes finais contam: "fim.de" costuma ser um espaço esquecido.
private val ENDINGS = setOf("com", "net", "org", "edu", "gov", "app", "dev", "io", "tv", "br")
private const val OPENING = "([{<\"'“‘«*_~"
private const val CLOSING = ".,;:!?…\"'”’»*_~>]}"

/** Os endereços de um texto. Percorre o texto uma vez só: quem escreve não consegue travar quem lê. */
fun findLinks(text: String): List<Link> {
    val found = mutableListOf<Link>()
    var at = 0
    while (at < text.length) {
        if (text[at].isWhitespace()) {
            at++
            continue
        }
        var end = at
        while (end < text.length && !text[end].isWhitespace()) end++
        linkIn(text, at, end)?.let(found::add)
        at = end
    }
    return found
}

private fun linkIn(text: String, from: Int, to: Int): Link? {
    val word = text.substring(from, to)
    val scheme = listOf("https://", "http://").map { word.indexOf(it, ignoreCase = true) }.filter { it >= 0 }.minOrNull()
    val start = scheme ?: word.indices.firstOrNull { word[it] !in OPENING } ?: return null
    var end = word.length
    while (end > start) {
        val last = word[end - 1]
        // Um parêntese só faz parte do endereço se abriu dentro dele, como na Wikipédia.
        val loose = last == ')' && word.substring(start, end).let { it.count { c -> c == ')' } > it.count { c -> c == '(' } }
        if (last in CLOSING || loose) end-- else break
    }
    val shown = word.substring(start, end)
    if (shown.length > MAX_URL) return null
    val rest = if (scheme != null) shown.substringAfter("://") else shown
    // "https://banco.com@outro.com" leva a outro.com: fica como texto.
    if ('@' in rest.takeWhile { it !in "/?#" }) return null
    val host = hostOf(rest)
    if (!isPublicName(host)) return null
    if (scheme == null) {
        val named = host.startsWith("www.", ignoreCase = true) || host.substringAfterLast('.').lowercase() in ENDINGS
        if (!named) return null
    }
    val secure = scheme == null || shown.startsWith("https", ignoreCase = true)
    return Link(from + start, from + end, (if (secure) "https://" else "http://") + rest)
}

private fun hostOf(rest: String) = rest.takeWhile { it !in "/?#:" }

/** Um nome da internet. Números de rede e nomes de dentro de casa não passam. */
fun isPublicName(host: String): Boolean {
    val labels = host.split('.')
    return host.length <= 253 && labels.size >= 2 && labels.all { label ->
        label.length in 1..63 && label.first() != '-' && label.last() != '-' &&
            label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
    } && labels.last().length >= 2 && labels.last().any { it !in '0'..'9' } &&
        labels.last().lowercase() !in setOf("local", "internal", "lan", "localhost")
}

/** O que uma página conta sobre si. */
class PageInfo(val title: String, val description: String, val picture: String?)

/** Lê só as marcas que as páginas põem para isto. `null` se ela não tem nem título. */
fun readPage(html: String): PageInfo? {
    val tags = HashMap<String, String>()
    var at = html.indexOf("<meta", ignoreCase = true)
    while (at >= 0) {
        val (attributes, end) = readAttributes(html, at + 5)
        val name = (attributes["property"] ?: attributes["name"])?.lowercase()
        val content = attributes["content"]
        if (name != null && !content.isNullOrBlank() && name !in tags) tags[name] = content
        at = html.indexOf("<meta", end, ignoreCase = true)
    }
    fun first(vararg names: String) = names.firstNotNullOfOrNull { tags[it] }
    val title = oneLine(decodeEntities(first("og:title", "twitter:title") ?: titleOf(html).orEmpty()), MAX_LINK_TITLE)
    if (title.isEmpty()) return null
    return PageInfo(
        title,
        oneLine(decodeEntities(first("og:description", "twitter:description", "description").orEmpty()), MAX_LINK_DESCRIPTION),
        first("og:image:secure_url", "og:image", "og:image:url", "twitter:image", "twitter:image:src")?.let { decodeEntities(it).trim() },
    )
}

private fun titleOf(html: String): String? {
    val open = html.indexOf("<title", ignoreCase = true).takeIf { it >= 0 } ?: return null
    val start = html.indexOf('>', open).takeIf { it >= 0 } ?: return null
    val end = html.indexOf('<', start).takeIf { it >= 0 } ?: return null
    return html.substring(start + 1, end)
}

/** Os atributos de uma marca e onde ela termina. */
private fun readAttributes(html: String, from: Int): Pair<Map<String, String>, Int> {
    val attributes = HashMap<String, String>()
    var at = from
    while (at < html.length && html[at] != '>') {
        if (html[at].isWhitespace() || html[at] == '/') {
            at++
            continue
        }
        val name = at
        while (at < html.length && !html[at].isWhitespace() && html[at] !in "=>") at++
        val key = html.substring(name, at).lowercase()
        while (at < html.length && html[at].isWhitespace()) at++
        if (at >= html.length || html[at] != '=') continue
        at++
        while (at < html.length && html[at].isWhitespace()) at++
        if (at >= html.length) break
        val quote = html[at].takeIf { it == '"' || it == '\'' }
        val start = if (quote != null) ++at else at
        while (at < html.length && if (quote != null) html[at] != quote else !html[at].isWhitespace() && html[at] != '>') at++
        if (key !in attributes) attributes[key] = html.substring(start, at)
        if (quote != null && at < html.length) at++
    }
    return attributes to at
}

private val ENTITIES = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "aacute" to "á", "agrave" to "à", "acirc" to "â", "atilde" to "ã", "eacute" to "é", "ecirc" to "ê", "iacute" to "í",
    "oacute" to "ó", "ocirc" to "ô", "otilde" to "õ", "uacute" to "ú", "uuml" to "ü", "ccedil" to "ç", "ntilde" to "ñ",
    "Aacute" to "Á", "Agrave" to "À", "Acirc" to "Â", "Atilde" to "Ã", "Eacute" to "É", "Ecirc" to "Ê", "Iacute" to "Í",
    "Oacute" to "Ó", "Ocirc" to "Ô", "Otilde" to "Õ", "Uacute" to "Ú", "Ccedil" to "Ç",
    "ndash" to "–", "mdash" to "—", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”",
    "laquo" to "«", "raquo" to "»", "bull" to "•", "middot" to "·", "ordf" to "ª", "ordm" to "º", "deg" to "°",
    "copy" to "©", "reg" to "®", "trade" to "™", "euro" to "€",
)

private fun decodeEntities(text: String): String {
    if ('&' !in text) return text
    return buildString {
        var at = 0
        while (at < text.length) {
            val end = if (text[at] == '&') text.indexOf(';', at).takeIf { it in at + 2..at + 10 } else null
            val decoded = end?.let { entity(text.substring(at + 1, it)) }
            if (decoded == null) append(text[at++]) else {
                append(decoded)
                at = end + 1
            }
        }
    }
}

private fun entity(name: String): String? {
    if (!name.startsWith('#')) return ENTITIES[name]
    val code = if (name.startsWith("#x", ignoreCase = true)) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
    return when (code) {
        null, in 0xD800..0xDFFF -> null
        in 1..0xFFFF -> code.toChar().toString()
        in 0x10000..0x10FFFF -> (code - 0x10000).let { charArrayOf((0xD800 + (it shr 10)).toChar(), (0xDC00 + (it and 0x3FF)).toChar()).concatToString() }
        else -> null
    }
}

/** Visita um endereço e monta a prévia. `null` se não deu, por qualquer motivo. */
fun interface LinkReader {
    suspend fun read(url: String): LinkPreview?
}

/**
 * As prévias dos links que esta pessoa manda. Quem visita a página é o aparelho dela, e só ele:
 * o servidor do Phup não fica sabendo do link, e quem recebe já ganha a prévia dentro da mensagem.
 */
class LinkPreviews(private val reader: LinkReader, private val store: LocalStore, private val scope: CoroutineScope) {
    private val _enabled = MutableStateFlow(store.get(ENABLED) != "false")
    val enabled = _enabled.asStateFlow()

    fun enable(on: Boolean) {
        store.put(ENABLED, on.toString())
        _enabled.value = on
    }

    private val lock = Mutex()
    private val recent = LinkedHashMap<String, Deferred<LinkPreview?>>()

    /** O campo de mensagem e o envio pedem o mesmo endereço, que é visitado uma vez só. */
    suspend fun read(url: String): LinkPreview? {
        if (!enabled.value) return null
        val visit = lock.withLock {
            recent.getOrPut(url) { scope.async { reader.read(url) } }.also {
                if (recent.size > MAX_RECENT) recent.remove(recent.keys.first())
            }
        }
        val preview = visit.await()
        // Pode ter faltado rede: da próxima vez, tenta de novo.
        if (preview == null) lock.withLock { if (recent[url] === visit) recent.remove(url) }
        return preview
    }

    private companion object {
        const val ENABLED = "previa"
        const val MAX_RECENT = 20
    }
}
