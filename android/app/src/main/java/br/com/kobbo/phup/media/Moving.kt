package br.com.kobbo.phup.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.FileType
import br.com.kobbo.phup.data.GifSearch
import br.com.kobbo.phup.data.MAX_AUTO_DOWNLOAD
import br.com.kobbo.phup.data.MAX_STICKER
import br.com.kobbo.phup.data.formatSize
import br.com.kobbo.phup.data.isKlipy
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request

/** Começo do caminho de uma imagem que vem dentro do app. */
const val ASSET = "asset:"
private const val MAX_SIDE = 720

/** Uma imagem que pode se mexer. [source] é um caminho, um [ASSET] ou um endereço do Klipy. */
@Composable
fun MovingPicture(source: String, description: String, modifier: Modifier = Modifier, crop: Boolean = false, onLoad: (Boolean) -> Unit = {}) {
    val context = LocalContext.current.applicationContext
    key(source) {
        val picture by produceState<Drawable?>(null) {
            val result = withContext(Dispatchers.IO) {
                try {
                    if (source.startsWith("https://")) RemotePictures.get(context, source).let { decode(context, it.path) } else decode(context, source)
                } catch (_: IOException) {
                    null
                }
            }
            value = result
            onLoad(result != null)
        }
        Box(modifier.semantics { contentDescription = description }) {
            AndroidView(
                factory = {
                    ImageView(it).apply {
                        scaleType = if (crop) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // quem descreve é a caixa em volta
                    }
                },
                modifier = Modifier.fillMaxSize(),
            ) { view ->
                if (view.drawable !== picture) {
                    view.setImageDrawable(picture)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) (picture as? AnimatedImageDrawable)?.start()
                }
            }
        }
    }
}

/** Antes do Android 9, só o primeiro quadro aparece. */
private fun decode(context: Context, source: String): Drawable {
    val asset = source.removePrefix(ASSET).takeIf { source.startsWith(ASSET) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val from = if (asset != null) ImageDecoder.createSource(context.assets, asset) else ImageDecoder.createSource(File(source))
        return ImageDecoder.decodeDrawable(from) { decoder, info, _ ->
            val scale = MAX_SIDE.toFloat() / max(info.size.width, info.size.height)
            if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        }
    }
    val bitmap = if (asset != null) {
        context.assets.open(asset).use(BitmapFactory::decodeStream)
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        BitmapFactory.decodeFile(source, BitmapFactory.Options().apply { inSampleSize = sample })
    }
    return BitmapDrawable(context.resources, bitmap ?: throw IOException("imagem inválida"))
}

/** Os GIFs da busca que este aparelho já viu, em uma pasta que o Android pode limpar. */
private object RemotePictures {
    private const val LIMIT = 80L * 1024 * 1024
    private val turns = Semaphore(6)

    suspend fun get(context: Context, url: String): File {
        if (!isKlipy(url)) throw IOException("endereço não permitido")
        val folder = File(context.cacheDir, "gifs").apply { mkdirs() }
        val target = File(folder, UUID.nameUUIDFromBytes(url.toByteArray()).toString())
        if (target.exists()) return target.also { it.setLastModified(System.currentTimeMillis()) }
        turns.withPermit {
            val temporary = File.createTempFile("gif", null, folder)
            try {
                GifSearch.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("GIF: ${response.code}")
                    val body = response.body!!
                    if (body.contentLength() > MAX_AUTO_DOWNLOAD) throw IOException("GIF grande demais")
                    val source = body.source()
                    if (source.request(MAX_AUTO_DOWNLOAD + 1)) throw IOException("GIF grande demais")
                    temporary.writeBytes(source.readByteArray())
                }
                if (!temporary.renameTo(target)) throw IOException("sem espaço")
            } finally {
                temporary.delete()
            }
        }
        val all = folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        var total = 0L
        for (file in all) {
            total += file.length()
            if (total > LIMIT) file.delete()
        }
        return target
    }
}

/**
 * O que veio do teclado ou do seletor. GIFs e figurinhas seguem como estão, para não perder o
 * movimento nem o fundo transparente; o resto vira foto.
 */
suspend fun importPicture(context: Context, uri: Uri, stickers: Boolean): Result<FileDraft> {
    val type = context.contentResolver.getType(uri).orEmpty()
    val kind = when {
        type == "image/gif" -> FileType.Gif
        stickers && (type.startsWith("image/webp") || type == "image/png") -> FileType.Sticker
        else -> null
    }
    if (kind != null) {
        val raw = importRaw(context, uri, kind)
        if (raw != null) return raw
    }
    return importPhoto(context, uri)?.let { Result.success(it) } ?: Result.failure(FileProblem("Não foi possível abrir a imagem"))
}

/** `null` se for grande demais para uma figurinha, e então ela segue como foto. */
private suspend fun importRaw(context: Context, uri: Uri, type: FileType): Result<FileDraft>? = withContext(Dispatchers.IO) {
    val limit = if (type == FileType.Gif) MAX_AUTO_DOWNLOAD else MAX_STICKER
    val target = File.createTempFile("imagem", null, context.cacheDir)
    try {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
        input.use { source ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > limit) {
                        target.delete()
                        return@withContext if (type == FileType.Gif) Result.failure(FileProblem("O GIF passa do limite de ${formatSize(10_000_000)}")) else null
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(target.path, bounds)
        if (bounds.outWidth <= 0) throw IOException()
        Result.success(FileDraft(type, target, bounds.outWidth, bounds.outHeight))
    } catch (_: IOException) {
        target.delete()
        Result.failure(FileProblem("Não foi possível abrir a imagem"))
    } catch (_: SecurityException) {
        target.delete()
        Result.failure(FileProblem("Não foi possível abrir a imagem"))
    }
}

/** Uma cópia do sticker, pronta para enviar. */
suspend fun stickerDraft(context: Context, source: String): FileDraft? = withContext(Dispatchers.IO) {
    try {
        val target = File.createTempFile("sticker", null, context.cacheDir)
        val input = if (source.startsWith(ASSET)) context.assets.open(source.removePrefix(ASSET)) else File(source).inputStream()
        input.use { from -> target.outputStream().use { from.copyTo(it) } }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(target.path, bounds)
        FileDraft(FileType.Sticker, target, bounds.outWidth, bounds.outHeight)
    } catch (_: IOException) {
        null
    }
}

@Suppress("DEPRECATION") // o formato novo só existe do Android 11 em diante
fun Bitmap.toSticker(context: Context): File {
    val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
    return File.createTempFile("sticker", null, context.cacheDir).also { file -> file.outputStream().use { compress(format, 85, it) } }
}
