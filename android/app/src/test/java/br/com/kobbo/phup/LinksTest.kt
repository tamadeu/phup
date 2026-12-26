package br.com.kobbo.phup

import br.com.kobbo.phup.data.LinkPreview
import br.com.kobbo.phup.data.PublicDns
import br.com.kobbo.phup.data.SharedContact
import br.com.kobbo.phup.data.SmallPicture
import br.com.kobbo.phup.data.WebLinkReader
import br.com.kobbo.phup.data.findLinks
import br.com.kobbo.phup.data.readPage
import br.com.kobbo.phup.data.siteOf
import java.io.File
import java.io.IOException
import java.net.InetAddress
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    private fun urls(text: String) = findLinks(text).map { it.url }

    @Test
    fun `acha os links no meio da conversa`() {
        assertEquals(listOf("https://phup.com.br/a?b=c&d=1#e"), urls("olha https://phup.com.br/a?b=c&d=1#e, que legal"))
        assertEquals(listOf("https://a.com", "http://b.org/x"), urls("https://a.com\nhttp://b.org/x."))
        assertEquals(listOf("https://www.exemplo.pt/x", "https://exemplo.com.br"), urls("www.exemplo.pt/x ou exemplo.com.br?!"))
        assertEquals(listOf("https://pt.wikipedia.org/wiki/Pato_(ave)"), urls("(https://pt.wikipedia.org/wiki/Pato_(ave))"))
        assertEquals(listOf("https://a.com/x"), urls("veja:https://a.com/x"))
        assertEquals(listOf("https://A.com/X"), urls("HTTPS://A.com/X"))
        val text = "vem (exemplo.com) ver"
        assertEquals("exemplo.com", findLinks(text).single().let { text.substring(it.start, it.end) })
    }

    @Test
    fun `o que nao e link fica como texto`() {
        val plain = "bia@exemplo.com fim.de semana 12.50 1.2.3.4 http://192.168.0.1/ http://localhost/a http://tv.local ... https:// " +
            "https://banco.com@outro.com/ http://exemplo https://-a.com"
        assertEquals(emptyList<String>(), urls(plain))
    }

    @Test
    fun `texto feito para travar nao trava`() {
        val start = System.nanoTime()
        for (text in listOf("a".repeat(4_000), "a.".repeat(2_000), "(".repeat(4_000), "https://a.com/" + ")".repeat(1_900))) findLinks(text)
        readPage("<meta ".repeat(100_000))
        assertTrue(System.nanoTime() - start < 5_000_000_000)
    }

    @Test
    fun `le o que a pagina conta sobre si`() {
        val page = readPage(
            """<html><head><title>Outro</title>
            <meta property="og:title" content="P&atilde;o de queijo &#8211; f&#xE1;cil &amp; r&aacute;pido">
            <meta content='Leva "20" minutos' property='og:description' /><META NAME=description CONTENT=x>
            <meta property="og:image" content="/foto.jpg?a=1&amp;b=2"></head>""",
        )!!
        assertEquals("Pão de queijo – fácil & rápido", page.title)
        assertEquals("Leva \"20\" minutos", page.description)
        assertEquals("/foto.jpg?a=1&b=2", page.picture)

        assertEquals("Só o título", readPage("<title data-x>\n Só  o título\u202E </title>")!!.title)
        assertNull(readPage("<p>nada"))
        assertNull(readPage("<meta property=\"og:title"))
    }

    @Test
    fun `mostra o endereco de verdade`() {
        assertEquals("exemplo.com.br", siteOf("https://www.Exemplo.com.br:443/a?b"))
    }

    /** Páginas de mentira, por endereço. Anota o que foi pedido. */
    private class Web(private val pages: Map<String, (Response.Builder) -> Response.Builder>) {
        val asked = mutableListOf<Request>()
        val folder: File = createTempDirectory("links").toFile()
        val reader = WebLinkReader(
            folder,
            shrink = { SmallPicture(it.reversedArray(), 200, 100) },
            client = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
                asked += chain.request()
                val page = pages[chain.request().url.toString()] ?: throw IOException("sem rede")
                val empty = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("").body("".toResponseBody())
                page(empty).build()
            }.build(),
        )
    }

    private fun html(text: String, type: String = "text/html; charset=utf-8") =
        { it: Response.Builder -> it.body(text.toByteArray().toResponseBody(type.toMediaType())) }

    private fun moved(to: String) = { it: Response.Builder -> it.code(301).header("Location", to) }

    @Test
    fun `visita a pagina por HTTPS e segue os desvios`() = runTest {
        val web = Web(
            mapOf(
                "https://a.com/" to moved("http://www.a.com/x"),
                "https://www.a.com/x" to html("<title>Oi</title><meta property=og:image content=foto.jpg>"),
                "https://www.a.com/foto.jpg" to { it.body(byteArrayOf(1, 2, 3).toResponseBody("image/jpeg".toMediaType())) },
            ),
        )
        val preview = web.reader.read("http://a.com")!!
        assertEquals(LinkPreview("http://a.com", "Oi", "", preview.picture, 200, 100), preview)
        assertArrayEquals(byteArrayOf(3, 2, 1), File(preview.picture!!).readBytes())
        assertTrue(web.asked.all { it.url.isHttps && it.header("Cookie") == null })
    }

    @Test
    fun `sem foto a previa ainda vale e o resto nao vira previa`() = runTest {
        val web = Web(
            mapOf(
                "https://a.com/" to html("<title>Oi</title><meta property=og:image content=https://b.com/x.png>"),
                "https://casa.com/" to moved("https://192.168.0.1/"),
                "https://volta.com/" to moved("https://volta.com/"),
                "https://pdf.com/" to html("<title>x</title>", "application/pdf"),
                "https://erro.com/" to { it.code(404) },
            ),
        )
        assertEquals(LinkPreview("https://a.com", "Oi"), web.reader.read("https://a.com"))
        for (url in listOf("https://casa.com", "https://volta.com", "https://pdf.com", "https://erro.com", "https://fora.com")) assertNull(url, web.reader.read(url))
        assertTrue(web.asked.none { it.url.host == "192.168.0.1" })
    }

    @Test
    fun `pagina antiga com outra codificacao`() = runTest {
        val page = "<meta charset=iso-8859-1><title>Ação</title>".toByteArray(Charsets.ISO_8859_1)
        val web = Web(mapOf("https://a.com/" to { it.body(page.toResponseBody("text/html".toMediaType())) }))
        assertEquals("Ação", web.reader.read("https://a.com")!!.title)
    }

    @Test
    fun `nome que aponta para dentro da rede e recusado`() {
        for (inside in listOf("127.0.0.1", "10.0.0.1", "192.168.1.1", "172.16.0.1", "169.254.1.1", "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "fe80::1")) {
            assertFalse(inside, PublicDns.isPublic(InetAddress.getByName(inside)))
        }
        for (outside in listOf("8.8.8.8", "100.128.0.1", "2606:4700::1")) assertTrue(outside, PublicDns.isPublic(InetAddress.getByName(outside)))
    }

    @Test
    fun `contato leva so nome e numero`() {
        assertEquals(SharedContact("Bia Lima", listOf("+55 (11) 9999-0000")), SharedContact(" Bia\n\u202ELima ", listOf("+55 (11) 9999-0000", "", "abc")).cleaned())
        assertEquals("06", SharedContact("", listOf("*#06#")).cleaned()!!.name)
        assertNull(SharedContact("Bia", listOf("#")).cleaned())
    }
}
