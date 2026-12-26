package br.com.kobbo.phup.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import kotlin.math.floor
import qrcode.raw.QRCodeProcessor

/** O que o QR code de uma pessoa leva. A câmera do celular também abre este endereço, e a página de lá chama o app. */
fun personLink(username: String) = "$SITE/u/$username"

private val PersonLink = Regex("(?:${Regex.escape(SITE)}|phup:/)/u/([a-z][a-z0-9_]{2,19})/?", RegexOption.IGNORE_CASE)

/** O usuário que um código ou endereço indica, ou `null` se ele não é do Phup. Qualquer um pode criar um: não confie nele. */
fun personIn(text: String): String? = PersonLink.matchEntire(text.trim())?.groupValues?.get(1)?.lowercase()

/** A margem branca que os leitores exigem em volta, em quadradinhos. */
const val QR_MARGIN = 4

/** Os quadradinhos do código, por linha. `true` é escuro. */
fun qrSquares(text: String): List<List<Boolean>> = QRCodeProcessor(text).encode().map { row -> row.map { it.dark } }

/** Sempre escuro sobre branco, em qualquer esquema de cores, para todo leitor conseguir ler. */
@Composable
fun QrCode(text: String, description: String, modifier: Modifier = Modifier) {
    val squares = remember(text) { qrSquares(text) }
    val ink = PhupColors.Ink
    Canvas(
        modifier.aspectRatio(1f).semantics {
            role = Role.Image
            contentDescription = description
        },
    ) {
        drawRect(Color.White)
        // Pontos inteiros, para não sobrar um risco claro entre os quadradinhos.
        val side = floor(size.width / (squares.size + 2 * QR_MARGIN))
        val start = floor((size.width - side * squares.size) / 2)
        squares.forEachIndexed { y, row ->
            row.forEachIndexed { x, dark ->
                if (dark) drawRect(ink, Offset(start + x * side, start + y * side), Size(side, side))
            }
        }
    }
}
