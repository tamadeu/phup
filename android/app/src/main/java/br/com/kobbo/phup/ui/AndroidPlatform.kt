package br.com.kobbo.phup.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.core.net.toUri
import br.com.kobbo.phup.data.LocalStore
import br.com.kobbo.phup.data.PhoneContact
import br.com.kobbo.phup.data.SharedContact
import br.com.kobbo.phup.media.openFile
import br.com.kobbo.phup.push.Notifier
import br.com.kobbo.phup.push.Schedule

private class AndroidPlatform(private val context: Context) : Platform {
    override fun toast(text: String, long: Boolean) =
        Toast.makeText(context, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

    override fun askForHelp() =
        context.open(Intent(Intent.ACTION_SENDTO, "mailto:$SUPPORT".toUri()).putExtra(Intent.EXTRA_SUBJECT, "Ajuda com o Phup"))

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

    override fun openPage(path: String) = context.open(Intent(Intent.ACTION_VIEW, "$SITE/$path".toUri()))

    override fun openFile(path: String, name: String) = openFile(context, path, name)

    override fun openPhoneContact(phone: PhoneContact) = openPhoneContact(context, phone)

    override fun copy(text: String) =
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Mensagem", text))

    override fun clearNotifications(chatId: String) = Notifier.cancel(context, chatId)

    override fun store(name: String): LocalStore = Preferences(context, name)

    override val sendsWhileClosed = true

    override val exactAlarms get() = Schedule.isExact(context)

    override fun askForExactAlarms() = Schedule.askForExact(context)
}

@Composable
actual fun rememberPlatform(): Platform {
    val context = LocalContext.current
    return remember(context) { AndroidPlatform(context) }
}

fun Context.open(intent: Intent) = try {
    startActivity(intent)
} catch (_: ActivityNotFoundException) {
    Toast.makeText(this, "Nenhum app para abrir isso. Procure em $SITE.", Toast.LENGTH_LONG).show()
}

class Preferences(context: Context, name: String) : LocalStore {
    private val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun get(key: String) = preferences.getString(key, null)

    override fun put(key: String, value: String) = preferences.edit { putString(key, value) }
}
