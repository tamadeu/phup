@file:OptIn(ExperimentalForeignApi::class)

package br.com.kobbo.phup.media

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.LocalFile
import br.com.kobbo.phup.data.MAX_AUTO_DOWNLOAD
import br.com.kobbo.phup.data.isKlipy
import br.com.kobbo.phup.data.publicWeb
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import org.jetbrains.skia.Image as SkiaImage
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.dataWithContentsOfFile
import platform.posix.uint8_tVar

actual fun deleteFile(path: String) {
    NSFileManager.defaultManager.removeItemAtPath(path, null)
}

/** Um GIF do Klipy vem direto dele, sem nada que diga de quem é a conta. */
private suspend fun load(source: String): ByteArray? {
    if (!isKlipy(source)) return read(source)
    return try {
        publicWeb.execute("GET", source, emptyMap(), null).takeIf { it.status == 200 && it.body.size <= MAX_AUTO_DOWNLOAD }?.body
    } catch (_: IOException) {
        null
    }
}

private fun read(path: String): ByteArray? {
    val data = NSData.dataWithContentsOfFile(path) ?: return null
    return data.bytes?.reinterpret<uint8_tVar>()?.readBytes(data.length.toInt())
}

@Composable
actual fun rememberPhoto(path: String, side: Int): State<ImageBitmap?> = key(path) {
    produceState<ImageBitmap?>(null) {
        value = withContext(Dispatchers.Default) {
            load(path)?.let { bytes -> runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() }
        }
    }
}

/** Depende da galeria, que ainda não foi ligada no iPhone. */
actual suspend fun toPortrait(photo: FileDraft): ByteArray? = null

/** Por enquanto, só o primeiro quadro. */
@Composable
actual fun MovingPicture(source: String, description: String, modifier: Modifier, crop: Boolean, onLoad: (Boolean) -> Unit) {
    val picture by rememberPhoto(source, 0)
    LaunchedEffect(picture) { if (picture != null) onLoad(true) }
    picture?.let { Image(it, description, modifier, contentScale = if (crop) ContentScale.Crop else ContentScale.Fit) }
}

@Composable
actual fun temporaryFolder(name: String): LocalFile = remember(name) { temporaryPlace(name) }

@Composable
actual fun rememberSaveFile(): (path: String, name: String) -> Unit = ::shareFile

@Composable
actual fun rememberSavePhoto(): (path: String) -> Unit = ::saveToGallery

@Composable
actual fun rememberMicrophone(): Microphone = remember { IosMicrophone() }

@Composable
actual fun rememberSpeaker(): Speaker = remember { IosSpeaker() }
