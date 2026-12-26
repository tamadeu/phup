package br.com.kobbo.phup.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.MediaFile
import br.com.kobbo.phup.data.formatDuration
import br.com.kobbo.phup.media.AudioPlayback
import br.com.kobbo.phup.media.AudioRecorder
import br.com.kobbo.phup.media.rememberPhoto
import br.com.kobbo.phup.media.rememberSavePhoto
import br.com.kobbo.phup.media.rememberSpeaker
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource

/** Uma foto da conversa em tela cheia, com zoom de pinça. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PhotoViewer(path: String, caption: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    LightStatusBarIcons()
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { change, pan, _ ->
        zoom = (zoom * change).coerceIn(1f, 5f)
        offset = if (zoom == 1f) Offset.Zero else offset + pan
    }
    val image by rememberPhoto(path, 1600)
    val save = rememberSavePhoto()
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures {} }) {
        image?.let {
            Image(
                it,
                caption.ifBlank { "Foto" },
                Modifier
                    .fillMaxSize()
                    .transformable(transform)
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = offset.x
                        translationY = offset.y
                    },
                contentScale = ContentScale.Fit,
            )
        }
        RoundButton(
            PhupIcons.Close, "Fechar foto", onClose,
            Modifier.statusBarsPadding().padding(8.dp), background = Color.Black.copy(alpha = 0.45f), tint = Color.White,
        )
        RoundButton(
            PhupIcons.Download, "Salvar na galeria", { save(path) },
            Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp),
            background = Color.Black.copy(alpha = 0.45f), tint = Color.White,
        )
        if (caption.isNotBlank()) {
            Text(
                caption,
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .navigationBarsPadding()
                    .padding(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoContent(photo: Content.Photo, mine: Boolean, onOptions: (() -> Unit)?, onOpen: (path: String) -> Unit) {
    // Fotos muito compridas são cortadas na conversa e aparecem inteiras ao abrir.
    val frame = Modifier
        .width(216.dp)
        .aspectRatio(photo.aspect.coerceIn(0.7f, 1.8f))
        .clip(RoundedCornerShape(14.dp))
        .background(PhupColors.Note)
    val description = photo.caption.ifBlank { "Foto" }
    when (val file = photo.file) {
        is MediaFile.Ready -> {
            val image by rememberPhoto(file.path, 800)
            Box(frame.combinedClickable(onClickLabel = "Ver foto", onLongClickLabel = "Opções", onLongClick = onOptions) { onOpen(file.path) }) {
                image?.let { Image(it, description, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
        }
        is MediaFile.Demo -> Image(painterResource(file.image!!), description, frame, contentScale = ContentScale.Crop)
        MediaFile.Loading, MediaFile.Waiting, is MediaFile.Remote -> Box(frame, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = PhupColors.Accent)
        }
        MediaFile.Gone -> Box(frame, contentAlignment = Alignment.Center) {
            Text(
                "Foto não disponível",
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.OnNote,
            )
        }
    }
    if (photo.caption.isNotBlank()) {
        MessageText(photo.caption, mine, onOptions, Modifier.width(216.dp).padding(start = 7.dp, end = 7.dp, top = 5.dp))
    }
}

/** O tocador de uma tela: para quando ela sai da frente. */
@Composable
fun rememberPlayback(): AudioPlayback {
    val speaker = rememberSpeaker()
    val playback = remember { AudioPlayback(speaker) }
    DisposableEffect(Unit) { onDispose { playback.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playback.pause() }
    LaunchedEffect(playback.playing) {
        while (playback.playing) {
            playback.tick()
            delay(50)
        }
    }
    return playback
}

@Composable
fun AudioContent(audio: Content.Audio, mine: Boolean, playback: AudioPlayback) {
    val platform = rememberPlatform()
    val muted = if (mine) PhupColors.MineMuted else PhupColors.Muted
    val file = audio.file
    if (file == MediaFile.Gone) {
        Text("Áudio não disponível", style = MaterialTheme.typography.bodyLarge, color = muted)
        return
    }
    val path = (file as? MediaFile.Ready)?.path
    val current = path != null && playback.path == path
    val playing = current && playback.playing
    val progress = if (current) playback.progress else 0f

    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (file == MediaFile.Loading) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), color = PhupColors.Accent, strokeWidth = 3.dp)
            }
        } else {
            RoundButton(
                icon = if (playing) PhupIcons.Pause else PhupIcons.Play,
                label = if (playing) "Pausar áudio" else "Ouvir áudio",
                onClick = { if (path != null) playback.toggle(path) else platform.notReady() },
                size = 36.dp,
                background = PhupColors.Action,
                tint = PhupColors.OnAction,
            )
        }
        val played = if (mine) PhupColors.MineAccent else PhupColors.Accent
        Bars(audio.waveform, Modifier.width(112.dp)) { index ->
            val reached = playing || progress > 0f
            if (!reached || index < progress * audio.waveform.size) played else played.copy(alpha = 0.35f)
        }
        val shown = if (current && progress > 0f) (audio.durationMs * progress).toLong() else audio.durationMs
        Text(formatDuration(shown), style = MaterialTheme.typography.labelMedium, color = muted)
    }
}

@Composable
private fun Bars(levels: List<Int>, modifier: Modifier = Modifier, color: (Int) -> Color) {
    Row(
        modifier.height(24.dp),
        horizontalArrangement = Arrangement.spacedBy(1.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        levels.forEachIndexed { index, level ->
            Box(
                Modifier
                    .weight(1f)
                    .height((3 + level * 0.21f).dp)
                    .clip(CircleShape)
                    .background(color(index)),
            )
        }
    }
}

/** Ocupa o lugar do campo de mensagem durante a gravação. */
@Composable
fun RowScope.RecordingBar(recorder: AudioRecorder) {
    LaunchedEffect(recorder) {
        while (true) {
            recorder.tick()
            delay(100)
        }
    }
    RoundButton(PhupIcons.Trash, "Apagar gravação", recorder::cancel, tint = PhupColors.Accent)
    Box(
        Modifier.size(12.dp).clip(CircleShape).background(if (recorder.recording) PhupColors.HangUp else PhupColors.Muted),
    )
    Text(
        formatDuration(recorder.elapsed),
        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
        modifier = Modifier.padding(horizontal = 12.dp),
    )
    val accent = PhupColors.Accent
    val recent = recorder.levels.takeLast(28)
    Bars(List(28 - recent.size) { 0 } + recent, Modifier.weight(1f)) { accent }
}
