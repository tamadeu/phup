package br.com.kobbo.phup.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.media.AudioRecorder
import br.com.kobbo.phup.media.importPhoto
import br.com.kobbo.phup.media.importPicture
import java.io.File
import kotlinx.coroutines.launch


@OptIn(ExperimentalMaterial3Api::class)
@Composable
actual fun PhotoSourceSheet(
    open: Boolean,
    onDismiss: () -> Unit,
    onRemove: (() -> Unit)?,
    more: @Composable () -> Unit,
    gifs: Boolean,
    side: Int,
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

/** Pede o microfone na primeira vez e começa a gravar. */
@Composable
actual fun rememberStartRecording(recorder: AudioRecorder, onStart: () -> Unit): () -> Unit {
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
