package br.com.kobbo.phup.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.MediaFile
import br.com.kobbo.phup.data.fileExtension
import br.com.kobbo.phup.data.formatSize
import br.com.kobbo.phup.media.importFile
import java.io.File
import kotlinx.coroutines.launch

private const val MAX_FILES = 10

/** Abre o seletor de arquivos do Android, que não pede permissão. */
@Composable
fun rememberPickFiles(onPick: (List<FileDraft>) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val results = uris.take(MAX_FILES).map { importFile(context, it) }
            val problem = results.firstNotNullOfOrNull { it.exceptionOrNull()?.message }
                ?: if (uris.size > MAX_FILES) "Só cabem $MAX_FILES arquivos por vez" else null
            if (problem != null) Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
            onPick(results.mapNotNull { it.getOrNull() })
        }
    }
    return { picker.launch(arrayOf("*/*")) }
}

@Composable
fun SendFilesDialog(files: List<FileDraft>, to: String, onDismiss: () -> Unit, onSend: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (files.size == 1) "Enviar arquivo?" else "Enviar ${files.size} arquivos?", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Para $to", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
                files.forEach { FileRow(it.name, detail(it.name, File(it.source).length()), PhupColors.Ink, PhupColors.Muted) }
            }
        },
        confirmButton = { TextButton(onSend) { Text("Enviar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

private fun detail(name: String, size: Long) =
    listOf(formatSize(size), fileExtension(name).uppercase()).filter { it.isNotEmpty() }.joinToString(" · ")

@Composable
private fun FileRow(name: String, detail: String, color: Color, muted: Color, modifier: Modifier = Modifier, icon: @Composable () -> Unit = { FileIcon() }) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        icon()
        Column(Modifier.widthIn(max = 200.dp)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = color,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(detail, style = MaterialTheme.typography.labelMedium, color = muted)
        }
    }
}

@Composable
private fun FileIcon(waiting: Boolean = false, moving: Boolean = false, progress: Float? = null) {
    Box(
        Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(PhupColors.Action),
        contentAlignment = Alignment.Center,
    ) {
        if (moving) {
            if (progress != null && progress > 0f) {
                CircularProgressIndicator({ progress }, Modifier.size(26.dp), color = PhupColors.OnAction, strokeWidth = 3.dp, trackColor = PhupColors.OnAction.copy(alpha = 0.25f))
            } else {
                CircularProgressIndicator(Modifier.size(26.dp), color = PhupColors.OnAction, strokeWidth = 3.dp)
            }
        } else {
            Icon(if (waiting) PhupIcons.Download else PhupIcons.File, contentDescription = null, tint = PhupColors.OnAction, modifier = Modifier.size(22.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileContent(content: Content.File, mine: Boolean, onOptions: (() -> Unit)?, onOpen: () -> Unit) {
    val file = content.file
    val percent = content.progress?.let { " · ${(it * 100).toInt()}%" }.orEmpty()
    val status = when (file) {
        MediaFile.Gone -> "Arquivo não disponível"
        MediaFile.Waiting -> "${detail(content.name, content.size)} · toque para baixar"
        else -> detail(content.name, content.size) + percent
    }
    val label = when (file) {
        is MediaFile.Ready -> "Abrir arquivo"
        MediaFile.Waiting -> "Baixar arquivo"
        else -> null
    }
    FileRow(
        content.name, status,
        color = if (mine) PhupColors.OnMine else PhupColors.Ink,
        muted = if (mine) PhupColors.MineMuted else PhupColors.Muted,
        modifier = Modifier
            .widthIn(min = 216.dp)
            .combinedClickable(
                interactionSource = null, indication = null, role = Role.Button,
                onClickLabel = label, onLongClickLabel = "Opções", onLongClick = onOptions,
            ) { if (label != null) onOpen() },
    ) {
        FileIcon(file == MediaFile.Waiting, file == MediaFile.Loading || content.progress != null, content.progress)
    }
}
