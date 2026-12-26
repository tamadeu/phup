@file:OptIn(ExperimentalForeignApi::class)

package br.com.kobbo.phup.media

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import br.com.kobbo.phup.data.FileDraft
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.dataWithContentsOfFile
import platform.posix.uint8_tVar

actual fun deleteFile(path: String) {
    NSFileManager.defaultManager.removeItemAtPath(path, null)
}

private fun read(path: String): ByteArray? {
    val data = NSData.dataWithContentsOfFile(path) ?: return null
    return data.bytes?.reinterpret<uint8_tVar>()?.readBytes(data.length.toInt())
}

@Composable
actual fun rememberPhoto(path: String, side: Int): State<ImageBitmap?> = key(path) {
    produceState<ImageBitmap?>(null) {
        value = withContext(Dispatchers.Default) {
            read(path)?.let { bytes -> runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() }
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
