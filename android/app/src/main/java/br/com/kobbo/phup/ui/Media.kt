package br.com.kobbo.phup.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.FileType
import br.com.kobbo.phup.data.MediaFile
import br.com.kobbo.phup.data.formatDuration
import br.com.kobbo.phup.media.AudioPlayback
import br.com.kobbo.phup.media.AudioRecorder
import br.com.kobbo.phup.media.MovingPicture
import br.com.kobbo.phup.media.importPhoto
import br.com.kobbo.phup.media.importPicture
import br.com.kobbo.phup.media.rememberPhoto
import br.com.kobbo.phup.media.PHOTO_SIDE
import br.com.kobbo.phup.media.rememberSavePhoto
import br.com.kobbo.phup.media.toPortrait
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Escolhe uma foto na galeria ou na câmera e a entrega já reduzida. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoSourceSheet(
    open: Boolean,
    onDismiss: () -> Unit,
    onRemove: (() -> Unit)? = null,
    /** Outras coisas para enviar, além de fotos. */
    more: @Composable () -> Unit = {},
    /** Entrega GIFs como estão, em vez de só o primeiro quadro. */
    gifs: Boolean = false,
    /** O lado maior da foto entregue, em pontos. */
    side: Int = PHOTO_SIDE,
    onPhoto: (FileDraft) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // O Android pode encerrar o app enquanto a câmera está aberta.
    var shot by rememberSaveable { mutableStateOf<String?>(null) }

    fun use(uri: Uri, after: () -> Unit = {}) {
        scope.launch {
            val photo = if (gifs) importPicture(context, uri, stickers = false) else importPhoto(context, uri, side)?.let { Result.success(it) }
            after()
            val problem = if (photo == null) "Não foi possível abrir a foto" else photo.exceptionOrNull()?.message
            if (problem != null) Toast.makeText(context, problem, Toast.LENGTH_SHORT).show() else onPhoto(photo!!.getOrThrow())
        }
    }

    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) use(uri) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = shot?.let(::File) ?: return@rememberLauncherForActivityResult
        shot = null
        if (taken) use(Uri.fromFile(file)) { file.delete() } else file.delete()
    }

    fun shoot() {
        val folder = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File.createTempFile("foto", ".jpg", folder)
        shot = file.path
        try {
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.arquivos", file))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "Este aparelho não tem câmera", Toast.LENGTH_SHORT).show()
        }
    }

    // Por causa do vídeo nas chamadas, o Android passa a exigir a permissão até para abrir o app da câmera.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) shoot() else Toast.makeText(context, "Para tirar fotos, libere a câmera nas configurações do Android.", Toast.LENGTH_LONG).show()
    }

    if (!open) return
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        SourceRow(PhupIcons.Gallery, "Galeria") {
            onDismiss()
            gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        }
        SourceRow(PhupIcons.Camera, "Câmera") {
            onDismiss()
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                shoot()
            } else {
                permission.launch(Manifest.permission.CAMERA)
            }
        }
        more()
        if (onRemove != null) {
            SourceRow(PhupIcons.Trash, "Remover foto") {
                onDismiss()
                onRemove()
            }
        }
        Box(Modifier.navigationBarsPadding().height(12.dp))
    }
}

/** Troca uma foto de perfil ou de grupo. Entrega `null` para remover. */
@Composable
fun PortraitSheet(open: Boolean, hasPhoto: Boolean, onDismiss: () -> Unit, onChange: (ByteArray?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    PhotoSourceSheet(open, onDismiss, onRemove = { onChange(null) }.takeIf { hasPhoto }) { photo ->
        scope.launch {
            val portrait = toPortrait(photo)
            photo.source.delete()
            if (portrait != null) onChange(portrait) else Toast.makeText(context, "Não foi possível usar a foto", Toast.LENGTH_SHORT).show()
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
        val image by rememberPhoto(photo.source.path, 1600)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (photo.type == FileType.Gif) {
                MovingPicture(photo.source.path, "GIF escolhido", Modifier.fillMaxSize())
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

/** Uma foto da conversa em tela cheia, com zoom de pinça. */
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
        Text(
            photo.caption,
            style = MaterialTheme.typography.bodyLarge,
            color = if (mine) PhupColors.OnMine else PhupColors.Ink,
            modifier = Modifier.width(216.dp).padding(start = 7.dp, end = 7.dp, top = 5.dp),
        )
    }
}

/** O tocador de uma tela: para quando ela sai da frente. */
@Composable
fun rememberPlayback(): AudioPlayback {
    val context = LocalContext.current
    val playback = remember { AudioPlayback(context) }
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
    val context = LocalContext.current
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
                onClick = { if (path != null) playback.toggle(path) else context.notReady() },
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

/** Pede o microfone na primeira vez e começa a gravar. */
@Composable
fun rememberStartRecording(recorder: AudioRecorder, onStart: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val start = {
        onStart()
        if (!recorder.start()) Toast.makeText(context, "O microfone está ocupado", Toast.LENGTH_SHORT).show()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            start()
        } else {
            Toast.makeText(context, "Libere o microfone nas configurações do app para gravar", Toast.LENGTH_LONG).show()
        }
    }
    return {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) start() else permission.launch(Manifest.permission.RECORD_AUDIO)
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
