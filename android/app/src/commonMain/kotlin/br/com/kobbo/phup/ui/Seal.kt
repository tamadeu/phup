package br.com.kobbo.phup.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics

private const val COLUMNS = 10
private const val DIGITS = 60

/** Um dos quadrados do selo. */
data class SealTile(val shape: Int, val flipped: Boolean, val turned: Boolean, val colors: Int)

/**
 * O desenho de uma conversa, tirado do código de segurança. Cada número vira uma peça diferente das outras
 * nove, então desenhos iguais são códigos iguais. As cores somam os números anteriores: um que mude quase
 * sempre troca as cores dali em diante, para a diferença saltar aos olhos.
 *
 * Os dois celulares precisam chegar ao mesmo desenho, em qualquer versão do app. Não mude esta conta.
 */
fun sealOf(code: String?): List<SealTile>? {
    val digits = code.orEmpty().mapNotNull { it.digitToIntOrNull() }
    if (digits.size != DIGITS) return null
    var sum = 0
    return digits.mapIndexed { index, digit ->
        // A mesma forma virada de cabeça para baixo também troca de cor.
        sum += digit + digit / 5
        SealTile(digit % 5, flipped = digit >= 5, turned = (index % COLUMNS + index / COLUMNS) % 2 == 1, colors = sum % 5)
    }
}

/** Fundo e forma. Não seguem o esquema do app: o da outra pessoa pode ser outro. */
private val SealColors = listOf(
    Color(0xFFBFDDFB) to Color(0xFF1550C8),
    Color(0xFF1550C8) to Color.White,
    Color(0xFFE4F1FB) to Color(0xFFFF7A59),
    Color(0xFF123A7A) to Color(0xFFBFDDFB),
    Color(0xFF9FC9F4) to Color(0xFF123A7A),
)
val SealDark = Color(0xFF123A7A)

@Composable
fun Seal(tiles: List<SealTile>, modifier: Modifier = Modifier) {
    Canvas(
        modifier
            .aspectRatio(COLUMNS / (DIGITS / COLUMNS).toFloat())
            .semantics {
                role = Role.Image
                contentDescription = "Desenho desta conversa, feito do código de segurança"
            },
    ) {
        val side = size.width / COLUMNS
        tiles.forEachIndexed { index, tile ->
            withTransform({ translate(index % COLUMNS * side, index / COLUMNS * side) }) { drawTile(tile, side) }
        }
    }
}

private fun DrawScope.drawTile(tile: SealTile, side: Float) {
    val (paper, ink) = SealColors[tile.colors]
    val half = side / 2
    // Meio ponto a mais cobre a emenda entre os quadrados.
    drawRect(paper, size = Size(side + 0.5f, side + 0.5f))
    if (tile.shape == 2) {
        if (tile.flipped) {
            drawCircle(ink, side * 0.27f, Offset(half, half), style = Stroke(side * 0.16f))
        } else {
            drawCircle(ink, side * 0.35f, Offset(half, half))
        }
        return
    }
    val angle = (if (tile.flipped) 180f else 0f) + (if (tile.turned) 90f else 0f)
    withTransform({ rotate(angle, Offset(half, half)) }) {
        clipRect(0f, 0f, side, side) {
            when (tile.shape) {
                0 -> drawCircle(ink, side, Offset.Zero)
                1 -> drawCircle(ink, half, Offset(half, 0f))
                3 -> drawPath(
                    Path().apply {
                        lineTo(side, 0f)
                        lineTo(0f, side)
                        close()
                    },
                    ink,
                )
                else -> drawPath(
                    Path().apply {
                        lineTo(half, 0f)
                        arcTo(Rect(0f, 0f, side, side), -90f, 180f, false)
                        lineTo(0f, side)
                        close()
                    },
                    ink,
                )
            }
        }
    }
}
