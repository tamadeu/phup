package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.AlertSound
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.LocalStore
import br.com.kobbo.phup.data.PhoneContact
import br.com.kobbo.phup.data.SharedContact
import br.com.kobbo.phup.media.share
import br.com.kobbo.phup.media.shareFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenNotificationSettingsURLString
import platform.UIKit.UIPasteboard

internal class Notice(val text: String, val long: Boolean)

internal object IosPlatform : Platform {
    /** O iPhone não tem um recado que some sozinho: [Notices] desenha um igual ao do Android. */
    val notice = MutableStateFlow<Notice?>(null)

    override fun toast(text: String, long: Boolean) {
        notice.value = Notice(text, long)
    }

    override fun askForHelp() = open("mailto:$SUPPORT?subject=Ajuda%20com%20o%20Phup")

    override fun inviteFriends(username: String?) {
        share(invitation(username))
    }

    /** Por enquanto vai só o endereço, que abre a mesma conversa. */
    override fun shareCode(username: String) = inviteFriends(username)

    override fun openNotificationSettings() = open(UIApplicationOpenNotificationSettingsURLString)

    /** Depende da agenda, que ainda não foi ligada no iPhone. */
    override fun saveContact(contact: SharedContact) = notReady()

    /** O próprio iPhone pergunta antes de ligar. */
    override fun dial(number: String) = open("tel:" + number.filter { it in '0'..'9' || it == '+' })

    override fun openPage(path: String) = open("$SITE/$path")

    /** O iPhone oferece os apps que abrem o arquivo e também o de guardar em Arquivos. */
    override fun openFile(path: String, name: String) = shareFile(path, name)

    /** Depende da agenda, que ainda não foi ligada no iPhone. */
    override fun openPhoneContact(phone: PhoneContact) = notReady()

    override fun copy(text: String) {
        UIPasteboard.generalPasteboard.string = text
    }

    /** Os avisos do iPhone chegam em outra etapa. */
    override fun clearNotifications(chatId: String) = Unit

    override fun store(name: String): LocalStore = Preferences(name)

    override val sendsWhileClosed = false
    override val exactAlarms = true
    override fun askForExactAlarms() = Unit

    fun open(address: String) {
        val url = NSURL.URLWithString(address) ?: return
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>()) { opened ->
            if (!opened) toast("Nenhum app para abrir isso. Procure em $SITE.", long = true)
        }
    }
}

@Composable
actual fun rememberPlatform(): Platform = IosPlatform

@Composable
fun BoxScope.Notices() {
    val current by IosPlatform.notice.collectAsStateWithLifecycle()
    val notice = current ?: return
    LaunchedEffect(notice) {
        delay(if (notice.long) 3_500 else 2_000)
        IosPlatform.notice.compareAndSet(notice, null)
    }
    Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 90.dp)) {
        Text(
            notice.text,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White,
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

/** Preferências pequenas, na área do app. */
class Preferences(private val name: String) : LocalStore {
    private val defaults = NSUserDefaults.standardUserDefaults

    override fun get(key: String) = defaults.stringForKey("$name.$key")

    override fun put(key: String, value: String) = defaults.setObject(value, "$name.$key")
}

/** O iPhone não deixa um app usar os sons do sistema. */
@Composable
actual fun rememberSoundPicker(ringtone: Boolean, onPick: (AlertSound?) -> Unit): ((current: AlertSound?) -> Unit)? = null

// Ainda sem uso: no iPhone o texto do topo segue a aparência do sistema.
@Composable
actual fun SystemBars(palette: Palette) = Unit

@Composable
actual fun LightStatusBarIcons() = Unit

/** A câmera do iPhone ainda não foi ligada. */
@Composable
actual fun QrCamera(modifier: Modifier, onRead: (String) -> Unit) {
    Box(modifier.background(PhupColors.Card), contentAlignment = Alignment.Center) {
        Text("Ainda não disponível nesta versão", style = MaterialTheme.typography.bodyLarge, color = PhupColors.Ink)
    }
}

/** A galeria e a câmera do iPhone ainda não foram ligadas: por enquanto, só avisa. */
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
    LaunchedEffect(open) {
        if (open) {
            IosPlatform.notReady()
            onDismiss()
        }
    }
}
