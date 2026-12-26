package br.com.kobbo.phup.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import br.com.kobbo.phup.data.LocalStore
import br.com.kobbo.phup.data.SharedContact
import br.com.kobbo.phup.push.Notifier

private class AndroidPlatform(private val context: Context) : Platform {
    override fun toast(text: String, long: Boolean) =
        Toast.makeText(context, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

    override fun askForHelp() = context.askForHelp()

    override fun inviteFriends(username: String?) {
        val message = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, invitation(username))
        context.open(Intent.createChooser(message, null))
    }

    override fun shareCode(username: String) = shareCode(context, username)

    override fun openNotificationSettings() = Notifier.openSettings(context)

    override fun saveContact(contact: SharedContact) {
        val insert = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).putExtra(ContactsContract.Intents.Insert.NAME, contact.name)
        val fields = listOf(ContactsContract.Intents.Insert.PHONE, ContactsContract.Intents.Insert.SECONDARY_PHONE, ContactsContract.Intents.Insert.TERTIARY_PHONE)
        fields.zip(contact.phones).forEach { (field, phone) -> insert.putExtra(field, phone) }
        context.open(insert)
    }

    override fun dial(number: String) = context.open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
}

@Composable
actual fun rememberPlatform(): Platform {
    val context = LocalContext.current
    return remember(context) { AndroidPlatform(context) }
}

fun Context.notReady() = Toast.makeText(this, "Ainda não disponível nesta versão", Toast.LENGTH_SHORT).show()

class Preferences(context: Context, name: String) : LocalStore {
    private val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun get(key: String) = preferences.getString(key, null)

    override fun put(key: String, value: String) = preferences.edit { putString(key, value) }
}
