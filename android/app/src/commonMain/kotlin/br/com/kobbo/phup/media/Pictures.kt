package br.com.kobbo.phup.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.LocalFile

/** O lado maior das fotos das conversas, em pontos. */
const val PHOTO_SIDE = 1600

/** As letras miúdas de um documento precisam de mais pontos. */
const val DOCUMENT_SIDE = 2400

expect fun deleteFile(path: String)

/** Abre uma foto guardada no aparelho, com o lado maior perto de [side] pixels. */
@Composable
expect fun rememberPhoto(path: String, side: Int): State<ImageBitmap?>

/** Recorta o centro da foto em um quadrado pequeno, que cabe dentro de uma mensagem. */
expect suspend fun toPortrait(photo: FileDraft): ByteArray?

/** Uma imagem que pode se mexer. [source] é um caminho, uma imagem do app ou um endereço do Klipy. */
@Composable
expect fun MovingPicture(source: String, description: String, modifier: Modifier = Modifier, crop: Boolean = false, onLoad: (Boolean) -> Unit = {})

/** Uma pasta que o sistema pode esvaziar quando faltar espaço. */
@Composable
expect fun temporaryFolder(name: String): LocalFile

/** A pessoa escolhe onde salvar, o que dispensa permissão. */
@Composable
expect fun rememberSaveFile(): (path: String, name: String) -> Unit

/** Copia uma foto para a galeria. */
@Composable
expect fun rememberSavePhoto(): (path: String) -> Unit
