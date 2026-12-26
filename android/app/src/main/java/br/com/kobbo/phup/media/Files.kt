package br.com.kobbo.phup.media

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.FileType
import br.com.kobbo.phup.data.MAX_FILE
import br.com.kobbo.phup.data.fileExtension
import br.com.kobbo.phup.data.formatSize
import br.com.kobbo.phup.data.safeFileName
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** O que saiu errado, pronto para mostrar. */
class FileProblem(override val message: String) : IOException(message)

/** Copia o arquivo escolhido como ele é: diferente das fotos, nada é reduzido nem retirado. */
suspend fun importFile(context: Context, uri: Uri): Result<FileDraft> = withContext(Dispatchers.IO) {
    val target = File.createTempFile("arquivo", null, context.cacheDir)
    try {
        val name = safeFileName(displayName(context, uri) ?: uri.lastPathSegment.orEmpty())
        val input = context.contentResolver.openInputStream(uri) ?: throw FileProblem("Não foi possível abrir $name")
        input.use {
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = it.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_FILE) throw FileProblem("$name passa do limite de ${formatSize(100_000_000)}")
                    output.write(buffer, 0, read)
                }
            }
        }
        Result.success(FileDraft(FileType.File, target.path, name = name))
    } catch (e: Exception) {
        target.delete()
        when (e) {
            is FileProblem -> Result.failure(e)
            is IOException, is SecurityException -> Result.failure(FileProblem("Não foi possível abrir o arquivo"))
            else -> throw e
        }
    }
}

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
    }

private fun typeOf(name: String) =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(fileExtension(name)) ?: "application/octet-stream"

/** Abre em outro app, que recebe permissão só para este arquivo. */
fun openFile(context: Context, path: String, name: String) {
    if (fileExtension(name) == "apk") {
        Toast.makeText(context, "O Phup não instala aplicativos. Segure a mensagem para salvar o arquivo.", Toast.LENGTH_LONG).show()
        return
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.arquivos", File(path), name)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, typeOf(name))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Nenhum app deste celular abre este tipo de arquivo. Segure a mensagem para salvar.", Toast.LENGTH_LONG).show()
    }
}

private object SaveAs : ActivityResultContract<String, Uri?>() {
    override fun createIntent(context: Context, input: String) = Intent(Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType(typeOf(input))
        .putExtra(Intent.EXTRA_TITLE, input)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data
}

/** A pessoa escolhe onde salvar, o que dispensa permissão. */
@Composable
fun rememberSaveFile(): (path: String, name: String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var waiting by rememberSaveable { mutableStateOf<String?>(null) }
    val chooser = rememberLauncherForActivityResult(SaveAs) { uri ->
        val path = waiting
        waiting = null
        if (uri == null || path == null) return@rememberLauncherForActivityResult
        scope.launch {
            val done = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { output -> File(path).inputStream().use { it.copyTo(output) } } != null
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
            Toast.makeText(context, if (done) "Arquivo salvo" else "Não foi possível salvar o arquivo", Toast.LENGTH_SHORT).show()
        }
    }
    return { path, name ->
        waiting = path
        chooser.launch(name)
    }
}
