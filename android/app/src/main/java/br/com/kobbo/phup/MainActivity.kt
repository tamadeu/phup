package br.com.kobbo.phup

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.call.CallActivity
import br.com.kobbo.phup.data.AccountState
import br.com.kobbo.phup.push.Notifier
import br.com.kobbo.phup.ui.DemoCallScreen
import br.com.kobbo.phup.ui.LoginScreen
import br.com.kobbo.phup.ui.NotificationPermission
import br.com.kobbo.phup.ui.PhupNavigation
import br.com.kobbo.phup.ui.PhupTheme
import br.com.kobbo.phup.ui.SignUpScreen
import br.com.kobbo.phup.ui.WithCallBar
import br.com.kobbo.phup.ui.personIn
import br.com.kobbo.phup.ui.showBehindSystemBars
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** Conversa pedida por uma notificação, até a tela abri-la. */
    private val requestedChat = MutableStateFlow<String?>(null)

    /** Usuário de um endereço do Phup aberto fora do app, até a pessoa responder se quer a conversa. */
    private val requestedPerson = MutableStateFlow<String?>(null)

    private fun follow(intent: Intent) {
        requestedChat.value = intent.getStringExtra(Notifier.CHAT_ID)
        requestedPerson.value = intent.dataString?.let(::personIn)
    }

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
        follow(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Ao recriar a tela, a navegação já volta sozinha para onde estava.
        if (savedInstanceState == null) follow(intent)
        val app = application as PhupApp
        showBehindSystemBars(app.theme.scheme.value.palette)
        setContent {
            PhupTheme(app.theme) { PhupRoot(app, requestedChat, requestedPerson) }
        }
    }
}

@Composable
private fun PhupRoot(app: PhupApp, requestedChat: MutableStateFlow<String?>, requestedPerson: MutableStateFlow<String?>) {
    val context = LocalContext.current
    val startCall = { id: String, video: Boolean -> context.startActivity(CallActivity.call(context, id, video)) }
    val demoCall: @Composable (String, () -> Unit) -> Unit = { id, onEnd -> DemoCallScreen(app.demoRepository, id, onEnd) }
    val accounts = app.accounts
    if (accounts == null) {
        PhupNavigation(
            app.demoRepository, app.theme, requestedChat, requestedPerson, app.calls.ongoing,
            onCall = startCall, demoCall = demoCall, onLogout = null, onDeleteAccount = null,
        )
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
                    current.repository, app.theme, requestedChat, requestedPerson, app.calls.ongoing,
                    onCall = startCall,
                    demoCall = demoCall,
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
