package br.com.kobbo.phup.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import br.com.kobbo.phup.data.FileDraft

/** O lado maior das fotos das conversas, em pontos. */
const val PHOTO_SIDE = 1600

expect fun deleteFile(path: String)

/** Abre uma foto guardada no aparelho, com o lado maior perto de [side] pixels. */
@Composable
expect fun rememberPhoto(path: String, side: Int): State<ImageBitmap?>

/** Recorta o centro da foto em um quadrado pequeno, que cabe dentro de uma mensagem. */
expect suspend fun toPortrait(photo: FileDraft): ByteArray?

/** Uma imagem que pode se mexer. [source] é um caminho, uma imagem do app ou um endereço do Klipy. */
@Composable
expect fun MovingPicture(source: String, description: String, modifier: Modifier = Modifier, crop: Boolean = false, onLoad: (Boolean) -> Unit = {})
