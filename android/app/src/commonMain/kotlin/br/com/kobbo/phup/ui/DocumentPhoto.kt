package br.com.kobbo.phup.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import br.com.kobbo.phup.data.LocalFile
import br.com.kobbo.phup.data.diskDispatcher
import br.com.kobbo.phup.media.DOCUMENT_SIDE
import br.com.kobbo.phup.media.temporaryFolder
import kotlinx.coroutines.withContext

/** As fotos do documento, em uma pasta temporária do app. Elas só existem até o envio. */
class DocumentPhotos(private val folder: LocalFile) {
    fun keep(photo: LocalFile): String? {
        folder.makeFolders()
        val file = LocalFile(folder, photo.name)
        return if (photo.moveTo(file)) file.path else null.also { photo.delete() }
    }

    fun exists(path: String) = LocalFile(path).exists()

    /** Falha com [kotlinx.io.IOException] se a foto não está mais aqui. */
    suspend fun read(path: String): ByteArray = withContext(diskDispatcher) { LocalFile(path).readBytes() }

    fun delete(path: String) {
        LocalFile(path).delete()
    }

    fun clear() = folder.deleteAll()
}

@Composable
fun rememberDocumentPhotos(): DocumentPhotos {
    val folder = temporaryFolder("documento")
    return remember { DocumentPhotos(folder) }
}

/** Tira ou escolhe uma foto, com mais detalhe que as das conversas, e entrega o caminho dela. */
@Composable
fun DocumentPhotoSheet(open: Boolean, photos: DocumentPhotos, onDismiss: () -> Unit, onPhoto: (String) -> Unit) {
    val platform = rememberPlatform()
    PhotoSourceSheet(open, onDismiss, side = DOCUMENT_SIDE) { draft ->
        val path = photos.keep(LocalFile(draft.source))
        if (path != null) onPhoto(path) else platform.toast("Não foi possível guardar a foto")
    }
}
