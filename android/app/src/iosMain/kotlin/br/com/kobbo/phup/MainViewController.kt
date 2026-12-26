package br.com.kobbo.phup

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.call.OngoingCall
import br.com.kobbo.phup.data.AccountState
import br.com.kobbo.phup.data.Accounts
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.FakeChatRepository
import br.com.kobbo.phup.data.HttpApi
import br.com.kobbo.phup.data.IosAccountStorage
import br.com.kobbo.phup.data.LocalFile
import br.com.kobbo.phup.data.UrlSessionTransport
import br.com.kobbo.phup.ui.LoginScreen
import br.com.kobbo.phup.ui.Notices
import br.com.kobbo.phup.ui.PhupNavigation
import br.com.kobbo.phup.ui.PhupTheme
import br.com.kobbo.phup.ui.Preferences
import br.com.kobbo.phup.ui.SignUpScreen
import br.com.kobbo.phup.ui.ThemeSettings
import br.com.kobbo.phup.ui.notReady
import br.com.kobbo.phup.ui.rememberPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIViewController

/**
 * Tudo o que vive enquanto o app está aberto. Sem [server], ele abre com dados fictícios.
 * Com [folder], a conta fica separada da que o app usa: os testes põem duas pessoas para conversar.
 */
class PhupPhone(server: String?, folder: String? = null) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val visible = MutableStateFlow(true)
    internal val theme = ThemeSettings(Preferences("aparencia"))
    internal val demo by lazy { FakeChatRepository(scope) }
    val accounts: Accounts? = server?.takeIf { it.isNotEmpty() }?.let {
        Accounts(
            if (folder == null) IosAccountStorage() else IosAccountStorage(LocalFile(folder)),
            HttpApi(it.trimEnd('/'), UrlSessionTransport()), visible,
            pushToken = MutableStateFlow(null), network = MutableStateFlow(0), scope = scope, linkPreviews = null,
        )
    }

    init {
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) { visible.value = true }
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) { visible.value = false }
    }

    /** A tela que o app mostra. */
    fun screen(): UIViewController = ComposeUIViewController {
        PhupTheme(theme) {
            Box(Modifier.fillMaxSize()) {
                Root(this@PhupPhone)
                Notices()
            }
        }
    }
}

@Composable
private fun Root(phone: PhupPhone) {
    val accounts = phone.accounts ?: return Screens(phone, phone.demo, onLogout = null, onDeleteAccount = null)
    val state by accounts.state.collectAsStateWithLifecycle()
    when (val current = state) {
        is AccountState.SignedOut -> LoginScreen(accounts, current.notice)
        AccountState.MissingProfile -> SignUpScreen(accounts)
        // Outra conta, outra navegação: nada da sessão anterior sobra na tela.
        is AccountState.Ready -> key(current) { Screens(phone, current.repository, accounts::logout, accounts::deleteAccount) }
    }
}

/** As chamadas do iPhone chegam em outra etapa. */
private val noCalls = MutableStateFlow(emptyMap<String, OngoingCall>())
private val requestedChat = MutableStateFlow<String?>(null)
private val requestedPerson = MutableStateFlow<String?>(null)

@Composable
private fun Screens(phone: PhupPhone, repository: ChatRepository, onLogout: (() -> Unit)?, onDeleteAccount: (suspend () -> Unit)?) {
    val platform = rememberPlatform()
    PhupNavigation(
        repository, phone.theme, requestedChat, requestedPerson, noCalls,
        onCall = { _, _ -> platform.notReady() },
        demoCall = { _, onEnd -> onEnd() },
        onLogout = onLogout, onDeleteAccount = onDeleteAccount,
    )
}
