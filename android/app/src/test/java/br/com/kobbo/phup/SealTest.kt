package br.com.kobbo.phup

import br.com.kobbo.phup.ui.sealOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SealTest {
    private val code = "01234 56789 ".repeat(6).trim()

    @Test
    fun `cada número do código vira uma peça`() = assertEquals(60, sealOf(code)!!.size)

    @Test
    fun `sem o código inteiro não há desenho`() {
        assertNull(sealOf(null))
        assertNull(sealOf(""))
        assertNull(sealOf(code.dropLast(1)))
    }

    @Test
    fun `trocar qualquer número muda o desenho`() {
        val seal = sealOf(code)
        for (index in code.indices.filter { code[it].isDigit() }) {
            for (digit in '0'..'9') {
                if (digit != code[index]) assertNotEquals(seal, sealOf(code.replaceRange(index, index + 1, digit.toString())))
            }
        }
    }

    /** Celulares com versões diferentes do app precisam mostrar o mesmo desenho. */
    @Test
    fun `a conta não muda entre versões`() = assertEquals(
        "0a0 1b1 2a3 3b1 4a0 0B1 1A3 2B1 3A0 4B0",
        sealOf(code)!!.take(10).joinToString(" ") { tile ->
            val turn = if (tile.turned) 'b' else 'a'
            "${tile.shape}${if (tile.flipped) turn.uppercaseChar() else turn}${tile.colors}"
        },
    )
}
