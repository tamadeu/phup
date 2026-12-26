package br.com.kobbo.phup

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.AccountState
import br.com.kobbo.phup.push.Notifier
import br.com.kobbo.phup.ui.LoginScreen
import br.com.kobbo.phup.ui.NotificationPermission
import br.com.kobbo.phup.ui.PhupNavigation
import br.com.kobbo.phup.ui.PhupTheme
import br.com.kobbo.phup.ui.SignUpScreen
import br.com.kobbo.phup.ui.WithCallBar
import br.com.kobbo.phup.ui.showBehindSystemBars
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** Conversa pedida por uma notificação, até a tela abri-la. */
    private val requestedChat = MutableStateFlow<String?>(null)

    override fun onStart() {
        super.onStart()
        (application as PhupApp).conversationsShown = true
    }

    override fun onStop() {
        (application as PhupApp).conversationsShown = false
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        requestedChat.value = intent.getStringExtra(Notifier.CHAT_ID)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Ao recriar a tela, a navegação já volta sozinha para onde estava.
        if (savedInstanceState == null) requestedChat.value = intent.getStringExtra(Notifier.CHAT_ID)
        val app = application as PhupApp
        showBehindSystemBars(app.theme.scheme.value.palette)
        setContent {
            PhupTheme(app.theme) { PhupRoot(app, requestedChat) }
        }
    }
}

@Composable
private fun PhupRoot(app: PhupApp, requestedChat: MutableStateFlow<String?>) {
    val accounts = app.accounts
    if (accounts == null) {
        PhupNavigation(app.demoRepository, app.theme, requestedChat, app.calls.ongoing, onLogout = null, onDeleteAccount = null)
        return
    }
    val state by accounts.state.collectAsStateWithLifecycle()
    when (val current = state) {
        is AccountState.SignedOut -> LoginScreen(accounts, current.notice)
        AccountState.MissingProfile -> SignUpScreen(accounts)
        // Outra conta, outra navegação: nada da sessão anterior sobra na tela.
        is AccountState.Ready -> key(current) {
            NotificationPermission()
            WithCallBar(app.calls) {
                PhupNavigation(
                    current.repository, app.theme, requestedChat, app.calls.ongoing,
                    onLogout = {
                        Notifier.cancelAll(app)
                        accounts.logout()
                    },
                    onDeleteAccount = {
                        accounts.deleteAccount()
                        Notifier.cancelAll(app)
                    },
                )
            }
        }
    }
}
