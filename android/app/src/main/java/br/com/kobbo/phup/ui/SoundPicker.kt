package br.com.kobbo.phup.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.IntentCompat
import br.com.kobbo.phup.data.AlertSound

@Composable
actual fun rememberSoundPicker(ringtone: Boolean, onPick: (AlertSound?) -> Unit): ((current: AlertSound?) -> Unit)? {
    val context = LocalContext.current
    val standard = if (ringtone) Settings.System.DEFAULT_RINGTONE_URI else Settings.System.DEFAULT_NOTIFICATION_URI
    val launcher = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val uri = IntentCompat.getParcelableExtra(data, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            onPick(
                when (uri) {
                    null -> AlertSound("", "Sem som")
                    standard -> null
                    else -> AlertSound(uri.toString(), titleOf(context, uri))
                },
            )
        }
    }
    return { current ->
        val existing = when {
            current == null -> standard
            current.uri.isEmpty() -> null
            else -> Uri.parse(current.uri)
        }
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, if (ringtone) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, standard)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existing)
        try {
            launcher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "Este celular não tem uma lista de sons", Toast.LENGTH_SHORT).show()
        }
    }
}

private fun titleOf(context: Context, uri: Uri): String =
    try {
        RingtoneManager.getRingtone(context, uri)?.getTitle(context)
    } catch (_: SecurityException) {
        null
    } ?: "Som escolhido"
