@file:OptIn(ExperimentalForeignApi::class)

package br.com.kobbo.phup.media

import br.com.kobbo.phup.data.LocalFile
import br.com.kobbo.phup.data.diskDispatcher
import br.com.kobbo.phup.data.safeFileName
import br.com.kobbo.phup.ui.IosPlatform
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Photos.PHAssetChangeRequest
import platform.Photos.PHPhotoLibrary
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIImage

private val main = CoroutineScope(Dispatchers.Main)

fun temporaryPlace(name: String) = LocalFile(NSTemporaryDirectory().trimEnd('/') + "/" + name)

/** A folha do sistema, com os apps que aceitam [item]. */
internal fun share(item: Any) {
    val sheet = UIActivityViewController(listOf(item), null)
    UIApplication.sharedApplication.keyWindow?.rootViewController?.presentViewController(sheet, animated = true, completion = null)
}

/** Guardados, os arquivos não têm nome: quem recebe precisa de uma cópia com o nome certo. */
internal fun shareFile(path: String, name: String) {
    main.launch {
        val copy = try {
            withContext(diskDispatcher) {
                val folder = temporaryPlace("abrir").apply {
                    deleteAll()
                    makeFolders()
                }
                LocalFile(folder, safeFileName(name)).also { LocalFile(path).copyTo(it) }
            }
        } catch (_: IOException) {
            return@launch IosPlatform.toast("Não foi possível abrir o arquivo")
        }
        share(NSURL.fileURLWithPath(copy.path))
    }
}

/** O iPhone pede a permissão de guardar fotos na primeira vez. */
internal fun saveToGallery(path: String) {
    val image = UIImage.imageWithContentsOfFile(path) ?: return IosPlatform.toast("Não foi possível salvar a foto")
    PHPhotoLibrary.sharedPhotoLibrary().performChanges({ PHAssetChangeRequest.creationRequestForAssetFromImage(image) }) { done, _ ->
        main.launch { IosPlatform.toast(if (done) "Foto salva" else "Não foi possível salvar a foto") }
    }
}
