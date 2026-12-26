package br.com.kobbo.phup.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.FileType
import br.com.kobbo.phup.data.LocalFile
import br.com.kobbo.phup.data.MAX_LINK_PICTURE
import br.com.kobbo.phup.data.MAX_PORTRAIT
import br.com.kobbo.phup.data.SmallPicture
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val QUALITY = 82
private const val PORTRAIT_SIDE = 320
private const val LINK_SIDE = 480

/** Menor que isto, é um ícone ou um ponto invisível de contagem de visitas. */
private const val LINK_MINIMUM = 64

actual fun deleteFile(path: String) {
    File(path).delete()
}

/**
 * Prepara uma foto para enviar: reduz e regrava como JPEG. Regravar também tira os dados
 * escondidos no arquivo original, como o lugar onde a foto foi feita.
 */
suspend fun importPhoto(context: Context, uri: Uri, side: Int = PHOTO_SIDE): FileDraft? = withContext(Dispatchers.IO) {
    try {
        val bitmap = decode(context, uri, side)
        val file = File.createTempFile("foto", ".jpg", context.cacheDir)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        FileDraft(FileType.Photo, file.path, bitmap.width, bitmap.height)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

actual suspend fun toPortrait(photo: FileDraft): ByteArray? = withContext(Dispatchers.IO) {
    val source = BitmapFactory.decodeFile(photo.source) ?: return@withContext null
    val side = min(source.width, source.height)
    val scale = PORTRAIT_SIDE.toFloat() / side
    val matrix = Matrix().apply { postScale(scale, scale) }
    val square = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side, matrix, true)
    generateSequence(85) { it - 10 }.takeWhile { it > 0 }
        .map { quality -> ByteArrayOutputStream().also { square.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray() }
        .firstOrNull { it.size <= MAX_PORTRAIT }
}

/** A foto de uma prévia de link, pequena o bastante para ir dentro da mensagem. */
fun toLinkPicture(bytes: ByteArray): SmallPicture? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (min(bounds.outWidth, bounds.outHeight) < LINK_MINIMUM) return null
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds, LINK_SIDE) }
    val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    val scale = (LINK_SIDE.toFloat() / max(source.width, source.height)).coerceAtMost(1f)
    val picture = Bitmap.createBitmap(scaled(source.width, scale), scaled(source.height, scale), Bitmap.Config.ARGB_8888)
    // O JPEG não tem transparência, e sem o fundo um logotipo ficaria sobre preto.
    Canvas(picture).apply {
        drawColor(Color.WHITE)
        drawBitmap(source, null, Rect(0, 0, picture.width, picture.height), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    return generateSequence(80) { it - 10 }.takeWhile { it > 0 }
        .map { quality -> ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray() }
        .firstOrNull { it.size <= MAX_LINK_PICTURE }
        ?.let { SmallPicture(it, picture.width, picture.height) }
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

@Composable
actual fun rememberPhoto(path: String, side: Int): State<ImageBitmap?> {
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

@Composable
actual fun temporaryFolder(name: String): LocalFile {
    val context = LocalContext.current
    return remember(name) { LocalFile(File(context.cacheDir, name).path) }
}
