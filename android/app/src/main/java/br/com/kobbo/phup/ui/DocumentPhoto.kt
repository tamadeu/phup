package br.com.kobbo.phup.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import br.com.kobbo.phup.media.DOCUMENT_SIDE
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** As fotos do documento, em uma pasta temporária do app. Elas só existem até o envio. */
class DocumentPhotos(context: Context) {
    private val folder = File(context.cacheDir, "documento")

    fun keep(photo: File): String? {
        val file = File(folder.apply { mkdirs() }, photo.name)
        return if (photo.renameTo(file)) file.path else null.also { photo.delete() }
    }

    fun exists(path: String) = File(path).exists()

    @Throws(IOException::class)
    suspend fun read(path: String): ByteArray = withContext(Dispatchers.IO) { File(path).readBytes() }

    fun delete(path: String) {
        File(path).delete()
    }

    fun clear() {
        folder.deleteRecursively()
    }
}

@Composable
fun rememberDocumentPhotos(): DocumentPhotos {
    val context = LocalContext.current
    return remember { DocumentPhotos(context) }
}

/** Tira ou escolhe uma foto, com mais detalhe que as das conversas, e entrega o caminho dela. */
@Composable
fun DocumentPhotoSheet(open: Boolean, photos: DocumentPhotos, onDismiss: () -> Unit, onPhoto: (String) -> Unit) {
    val context = LocalContext.current
    PhotoSourceSheet(open, onDismiss, side = DOCUMENT_SIDE) { draft ->
        val path = photos.keep(File(draft.source))
        if (path != null) onPhoto(path) else Toast.makeText(context, "Não foi possível guardar a foto", Toast.LENGTH_SHORT).show()
    }
}
