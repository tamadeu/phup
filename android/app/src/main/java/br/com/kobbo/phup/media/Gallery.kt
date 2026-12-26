package br.com.kobbo.phup.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Copia uma foto para a galeria. Do Android 10 em diante isso não pede permissão;
 * antes, a pessoa escolhe a pasta, o que também dispensa a permissão.
 */
@Composable
actual fun rememberSavePhoto(): (path: String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var waiting by rememberSaveable { mutableStateOf<String?>(null) }

    fun save(path: String, target: suspend () -> Uri?) {
        scope.launch {
            val done = withContext(Dispatchers.IO) {
                try {
                    val uri = target() ?: return@withContext false
                    copy(context, path, uri)
                    true
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
            Toast.makeText(context, if (done) "Foto salva" else "Não foi possível salvar a foto", Toast.LENGTH_SHORT).show()
        }
    }

    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        val path = waiting
        waiting = null
        if (uri != null && path != null) save(path) { uri }
    }
    return { path ->
        val name = "Phup ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss"))}.jpg"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            save(path) { newInGallery(context, name) }
        } else {
            waiting = path
            chooser.launch(name)
        }
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun newInGallery(context: Context, name: String): Uri? {
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Phup")
    }
    return context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
}

private fun copy(context: Context, path: String, uri: Uri) {
    val output = context.contentResolver.openOutputStream(uri) ?: throw IOException("destino indisponível")
    output.use { File(path).inputStream().use { input -> input.copyTo(it) } }
}
