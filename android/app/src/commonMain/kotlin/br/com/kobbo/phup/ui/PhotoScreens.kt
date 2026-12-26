package br.com.kobbo.phup.ui

import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.FileType
import br.com.kobbo.phup.media.deleteFile
import br.com.kobbo.phup.media.MovingPicture
import br.com.kobbo.phup.media.rememberPhoto
import br.com.kobbo.phup.media.toPortrait
import kotlinx.coroutines.launch

/** Troca uma foto de perfil ou de grupo. Entrega `null` para remover. */
@Composable
fun PortraitSheet(open: Boolean, hasPhoto: Boolean, onDismiss: () -> Unit, onChange: (ByteArray?) -> Unit) {
    val platform = rememberPlatform()
    val scope = rememberCoroutineScope()
    PhotoSourceSheet(open, onDismiss, onRemove = { onChange(null) }.takeIf { hasPhoto }) { photo ->
        scope.launch {
            val portrait = toPortrait(photo)
            deleteFile(photo.source)
            if (portrait != null) onChange(portrait) else platform.toast("Não foi possível usar a foto")
        }
    }
}

@Composable
fun SourceRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(PhupColors.Soft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = PhupColors.Accent)
        }
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

/** A foto em tela cheia, antes de enviar, com espaço para a legenda. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PhotoPreview(
    photo: FileDraft,
    onCancel: () -> Unit,
    sendLabel: String = "Enviar foto",
    canSend: Boolean = true,
    above: @Composable () -> Unit = {},
    onSend: (String) -> Unit,
) {
    var caption by rememberSaveable { mutableStateOf("") }
    BackHandler(onBack = onCancel)
    LightStatusBarIcons()
    Column(
        Modifier.fillMaxSize().background(PhupColors.Ink).pointerInput(Unit) { detectTapGestures {} },
    ) {
        RoundButton(PhupIcons.Close, "Descartar foto", onCancel, Modifier.statusBarsPadding().padding(8.dp), tint = Color.White)
        val image by rememberPhoto(photo.source, 1600)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (photo.type == FileType.Gif) {
                MovingPicture(photo.source, "GIF escolhido", Modifier.fillMaxSize())
            } else {
                image?.let { Image(it, "Foto escolhida", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
        }
        above()
        Row(
            Modifier.navigationBarsPadding().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (photo.type == FileType.Gif) Box(Modifier.weight(1f)) else BasicTextField(
                value = caption,
                onValueChange = { caption = it.take(1_000) },
                maxLines = 4,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = PhupColors.Ink),
                cursorBrush = SolidColor(PhupColors.Accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.weight(1f),
            ) { field ->
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.White)
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (caption.isEmpty()) {
                        Text("Legenda", style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
                    }
                    field()
                }
            }
            RoundButton(
                PhupIcons.Send, sendLabel, { if (canSend) onSend(caption) },
                size = 48.dp,
                background = if (canSend) PhupColors.Action else PhupColors.Soft,
                tint = if (canSend) PhupColors.OnAction else PhupColors.Muted,
            )
        }
    }
}
