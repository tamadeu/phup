package br.com.kobbo.phup

import br.com.kobbo.phup.ui.QR_MARGIN
import br.com.kobbo.phup.ui.personIn
import br.com.kobbo.phup.ui.personLink
import br.com.kobbo.phup.ui.qrSquares
import br.com.kobbo.phup.ui.readQr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrCodeTest {
    /** O código desenhado em tons de cinza, com sobra no fim de cada linha, como nas câmeras. */
    private fun photograph(text: String, side: Int = 6): String? {
        val squares = qrSquares(text)
        val width = (squares.size + 2 * QR_MARGIN) * side
        val stride = width + 32
        val light = ByteArray(stride * width) { index ->
            val dark = squares.getOrNull(index / stride / side - QR_MARGIN)?.getOrNull(index % stride / side - QR_MARGIN) == true
            if (dark) 20 else 230.toByte()
        }
        return readQr(light, stride, width, width)
    }

    @Test
    fun `a câmera lê o código que o app desenha`() {
        for (username in listOf("ana", "joao_silva9", "a".repeat(20))) {
            assertEquals(username, personIn(photograph(personLink(username)).orEmpty()))
        }
    }

    @Test
    fun `sem código na imagem não há leitura`() = assertNull(readQr(ByteArray(200 * 200) { 127 }, 200, 200, 200))

    @Test
    fun `entende o endereço da página e o do app`() {
        assertEquals("ana", personIn("https://phup.kobbo.com.br/u/ana"))
        assertEquals("ana", personIn(" HTTPS://PHUP.KOBBO.COM.BR/u/Ana/ "))
        assertEquals("ana_1", personIn("phup://u/ana_1"))
    }

    @Test
    fun `recusa o que não é do Phup`() {
        for (text in listOf(
            "", "ana", "@ana", "https://exemplo.com/u/ana", "http://phup.kobbo.com.br/u/ana", "https://phup.kobbo.com.br.exemplo.com/u/ana",
            "https://phupxkobbo.com.br/u/ana", "https://phup.kobbo.com.br/u/ana?x=1", "https://phup.kobbo.com.br/u/an", "phup://u/ana/bia",
            "phup://u/${"a".repeat(21)}", "phup://u/josé", "phup://chat/ana",
        )) assertNull(text, personIn(text))
    }
}
