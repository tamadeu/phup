package br.com.kobbo.phup.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.PickContact
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import br.com.kobbo.phup.data.PhoneContact
import br.com.kobbo.phup.data.SharedContact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Abre a agenda do celular para a pessoa escolher um contato. O Android entrega só o escolhido,
 * então o app não precisa da permissão de ler a agenda.
 */
@Composable
fun rememberLinkContact(onPick: (PhoneContact) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(PickContact()) { uri ->
        if (uri != null) scope.launch {
            val contact = withContext(Dispatchers.IO) { read(context, uri) }
            if (contact != null) onPick(contact) else Toast.makeText(context, "Não foi possível ler esse contato", Toast.LENGTH_SHORT).show()
        }
    }
    return {
        try {
            picker.launch(null)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "Este celular não tem app de contatos", Toast.LENGTH_SHORT).show()
        }
    }
}

private object PickPhone : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit) = Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE)
    override fun parseResult(resultCode: Int, intent: Intent?) = intent?.data?.takeIf { resultCode == Activity.RESULT_OK }
}

/** Abre a agenda para a pessoa escolher um número. O app recebe só ele e o nome, também sem permissão. */
@Composable
fun rememberPickPhone(onPick: (SharedContact) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(PickPhone) { uri ->
        if (uri != null) scope.launch {
            val contact = withContext(Dispatchers.IO) { readPhone(context, uri) }
            if (contact != null) onPick(contact) else Toast.makeText(context, "Não foi possível ler esse contato", Toast.LENGTH_SHORT).show()
        }
    }
    return {
        try {
            picker.launch(Unit)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "Este celular não tem app de contatos", Toast.LENGTH_SHORT).show()
        }
    }
}

private fun readPhone(context: Context, uri: Uri): SharedContact? = try {
    context.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER), null, null, null)?.use {
        if (it.moveToFirst()) SharedContact(it.getString(0).orEmpty(), listOf(it.getString(1).orEmpty())).cleaned() else null
    }
} catch (_: SecurityException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

private fun read(context: Context, uri: Uri): PhoneContact? = try {
    context.contentResolver.query(uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0)?.takeIf { name -> name.isNotBlank() }?.let { name -> PhoneContact(uri.toString(), name) } else null
    }
} catch (_: SecurityException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

fun openPhoneContact(context: Context, phone: PhoneContact) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(phone.uri)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Não foi possível abrir esse contato", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, "Não foi possível abrir esse contato", Toast.LENGTH_SHORT).show()
    }
}
