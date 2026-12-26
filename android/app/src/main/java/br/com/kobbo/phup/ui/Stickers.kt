package br.com.kobbo.phup.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.media.ASSET
import br.com.kobbo.phup.media.MovingPicture
import br.com.kobbo.phup.media.deleteFile
import br.com.kobbo.phup.media.importPhoto
import br.com.kobbo.phup.media.importPicture
import br.com.kobbo.phup.media.stickerDraft
import br.com.kobbo.phup.media.toSticker
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val STICKER_SIDE = 512

@OptIn(ExperimentalFoundationApi::class)
@Composable
actual fun StickerGrid(repository: ChatRepository, modifier: Modifier, onSend: (FileDraft) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mine by repository.stickers.all.collectAsStateWithLifecycle()
    val pack = remember { context.assets.list("stickers").orEmpty().sorted().map { "${ASSET}stickers/$it" } }
    var removing by remember { mutableStateOf<String?>(null) }
    var making by remember { mutableStateOf<Bitmap?>(null) }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            making = readForSticker(context, uri)
            if (making == null) Toast.makeText(context, "Não foi possível abrir a imagem", Toast.LENGTH_SHORT).show()
        }
    }
    val send = { source: String -> scope.launch { stickerDraft(context, source)?.let(onSend) } }
    LazyVerticalGrid(
        GridCells.Adaptive(78.dp), modifier.padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { GridTitle("Meus stickers") }
        item {
            Column(
                Modifier.aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(PhupColors.Soft)
                    .clickable(role = Role.Button) { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(PhupIcons.Plus, contentDescription = null, tint = PhupColors.Accent)
                Text("Criar", style = MaterialTheme.typography.labelMedium, color = PhupColors.Accent)
            }
        }
        items(mine, key = { it }) { path ->
            MovingPicture(
                path, "Meu sticker",
                Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).combinedClickable(
                    role = Role.Button, onLongClickLabel = "Remover", onLongClick = { removing = path },
                ) { send(path) },
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) { GridTitle("Phup") }
        items(pack, key = { it }) { source ->
            MovingPicture(source, stickerName(source), Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { send(source) })
        }
    }
    removing?.let { path ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remover dos meus stickers?", style = MaterialTheme.typography.titleLarge) },
            text = { Text("Ele continua nas conversas em que já foi enviado.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton({
                    scope.launch { repository.stickers.remove(path) }
                    removing = null
                }) { Text("Remover") }
            },
            dismissButton = { TextButton({ removing = null }) { Text("Cancelar") } },
        )
    }
    making?.let { picture ->
        StickerMaker(picture, onDismiss = { making = null }) { sticker ->
            making = null
            scope.launch {
                val file = withContext(Dispatchers.IO) { sticker.toSticker(context) }
                val kept = repository.stickers.keep(file.path)
                file.delete()
                if (!kept) Toast.makeText(context, "Não foi possível guardar o sticker", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/** "01-boa-noite.webp" vira "Sticker boa noite". */
private fun stickerName(source: String) = "Sticker " + source.substringAfterLast('/').substringBeforeLast('.').substringAfter('-').replace('-', ' ')

private suspend fun readForSticker(context: Context, uri: Uri): Bitmap? {
    val type = context.contentResolver.getType(uri)
    // Regravar como foto perderia o fundo transparente.
    if (type == "image/png" || type == "image/webp") {
        return withContext(Dispatchers.IO) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= STICKER_SIDE) sample *= 2
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
    }
    val photo = importPhoto(context, uri) ?: return null
    return withContext(Dispatchers.IO) { BitmapFactory.decodeFile(photo.source).also { deleteFile(photo.source) } }
}

private enum class Cut(val label: String) { Circle("Círculo"), Square("Quadrado"), Whole("Inteira") }

/** O recorte escolhido, em 512 por 512, com a borda branca de adesivo. */
private fun Bitmap.cut(cut: Cut): Bitmap {
    val out = Bitmap.createBitmap(STICKER_SIDE, STICKER_SIDE, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val side = STICKER_SIDE.toFloat()
    if (cut == Cut.Whole) {
        val scale = side / max(width, height)
        canvas.translate((side - width * scale) / 2, (side - height * scale) / 2)
        canvas.scale(scale, scale)
        canvas.drawBitmap(this, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }
    val scale = side / min(width, height)
    val shader = BitmapShader(this, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(android.graphics.Matrix().apply {
            setScale(scale, scale)
            postTranslate((side - width * scale) / 2, (side - height * scale) / 2)
        })
    }
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
    if (cut == Cut.Circle) {
        canvas.drawCircle(side / 2, side / 2, side / 2 - 2, white)
        canvas.drawCircle(side / 2, side / 2, side / 2 - 16, picture)
    } else {
        canvas.drawRoundRect(2f, 2f, side - 2, side - 2, 92f, 92f, white)
        canvas.drawRoundRect(16f, 16f, side - 16, side - 16, 78f, 78f, picture)
    }
    return out
}

@Composable
private fun StickerMaker(picture: Bitmap, onDismiss: () -> Unit, onDone: (Bitmap) -> Unit) {
    var cut by remember { mutableStateOf(if (picture.hasAlpha()) Cut.Whole else Cut.Circle) }
    val result = remember(picture, cut) { picture.cut(cut) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Novo sticker", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.clip(RoundedCornerShape(20.dp)).background(PhupColors.ChatBackground).padding(16.dp)) {
                    Image(result.asImageBitmap(), "Como o sticker fica", Modifier.size(190.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Cut.entries.forEach {
                        Text(
                            it.label,
                            Modifier
                                .clip(CircleShape)
                                .background(if (cut == it) PhupColors.Action else PhupColors.Soft)
                                .clickable(role = Role.RadioButton) { cut = it }
                                .semantics { selected = cut == it }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (cut == it) PhupColors.OnAction else PhupColors.Accent,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton({ onDone(result) }) { Text("Guardar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

@Composable
actual fun rememberPickGif(onPick: (FileDraft) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            importPicture(context, uri, stickers = false)
                .onSuccess(onPick)
                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
        }
    }
    return { picker.launch(PickVisualMediaRequest(PickVisualMedia.SingleMimeType("image/gif"))) }
}
