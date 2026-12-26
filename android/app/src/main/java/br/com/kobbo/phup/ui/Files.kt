package br.com.kobbo.phup.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.media.importFile
import kotlinx.coroutines.launch

private const val MAX_FILES = 10

/** Abre o seletor de arquivos do Android, que não pede permissão. */
@Composable
actual fun rememberPickFiles(onPick: (List<FileDraft>) -> Unit): () -> Unit {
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
