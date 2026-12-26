package br.com.kobbo.phup.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.FileType
import br.com.kobbo.phup.data.MAX_PORTRAIT
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val PHOTO_SIDE = 1600

/** As letras miúdas de um documento precisam de mais pontos. */
const val DOCUMENT_SIDE = 2400
private const val QUALITY = 82
private const val PORTRAIT_SIDE = 320

/**
 * Prepara uma foto para enviar: reduz e regrava como JPEG. Regravar também tira os dados
 * escondidos no arquivo original, como o lugar onde a foto foi feita.
 */
suspend fun importPhoto(context: Context, uri: Uri, side: Int = PHOTO_SIDE): FileDraft? = withContext(Dispatchers.IO) {
    try {
        val bitmap = decode(context, uri, side)
        val file = File.createTempFile("foto", ".jpg", context.cacheDir)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        FileDraft(FileType.Photo, file, bitmap.width, bitmap.height)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

/** Recorta o centro da foto em um quadrado pequeno, que cabe dentro de uma mensagem. */
suspend fun toPortrait(photo: FileDraft): ByteArray? = withContext(Dispatchers.IO) {
    val source = BitmapFactory.decodeFile(photo.source.path) ?: return@withContext null
    val side = min(source.width, source.height)
    val scale = PORTRAIT_SIDE.toFloat() / side
    val matrix = Matrix().apply { postScale(scale, scale) }
    val square = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side, matrix, true)
    generateSequence(85) { it - 10 }.takeWhile { it > 0 }
        .map { quality -> ByteArrayOutputStream().also { square.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray() }
        .firstOrNull { it.size <= MAX_PORTRAIT }
}

private fun decode(context: Context, uri: Uri, side: Int): Bitmap {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        // Já aplica a rotação gravada pela câmera.
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = side.toFloat() / max(info.size.width, info.size.height)
            if (scale < 1) {
                decoder.setTargetSize(scaled(info.size.width, scale), scaled(info.size.height, scale))
            }
        }
    }
    fun <T> read(block: (java.io.InputStream) -> T): T =
        (context.contentResolver.openInputStream(uri) ?: throw IOException("foto indisponível")).use(block)

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    read { BitmapFactory.decodeStream(it, null, bounds) }
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds, side) }
    val raw = read { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("foto inválida")
    val degrees = when (read { ExifInterface(it) }.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    val scale = (side.toFloat() / max(raw.width, raw.height)).coerceAtMost(1f)
    val matrix = Matrix().apply {
        postScale(scale, scale)
        postRotate(degrees)
    }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
}

private fun scaled(side: Int, scale: Float) = (side * scale).roundToInt().coerceAtLeast(1)

/** A maior redução que ainda deixa a imagem com pelo menos [side] no lado maior. */
private fun sampleSize(bounds: BitmapFactory.Options, side: Int): Int {
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= side) sample *= 2
    return sample
}

private val cache = object : LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

/** Abre uma foto guardada no aparelho, com o lado maior perto de [side] pixels. */
@Composable
fun rememberPhoto(path: String, side: Int): State<ImageBitmap?> {
    val name = "$side/$path"
    // Com outro caminho, começa do zero: senão a foto anterior continuaria na tela.
    return key(name) {
        produceState(cache.get(name), name) {
            if (value != null) return@produceState
            value = withContext(Dispatchers.IO) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds, side) }
                BitmapFactory.decodeFile(path, options)?.asImageBitmap()
            }?.also { cache.put(name, it) }
        }
    }
}
