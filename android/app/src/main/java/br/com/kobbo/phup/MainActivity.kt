package br.com.kobbo.phup

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.AccountState
import br.com.kobbo.phup.ui.LoginScreen
import br.com.kobbo.phup.ui.PhupNavigation
import br.com.kobbo.phup.ui.PhupTheme
import br.com.kobbo.phup.ui.ProfileScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val app = application as PhupApp
        setContent {
            PhupTheme { PhupRoot(app) }
        }
    }
}

@Composable
private fun PhupRoot(app: PhupApp) {
    val accounts = app.accounts
    if (accounts == null) {
        PhupNavigation(app.demoRepository, onLogout = null)
        return
    }
    val state by accounts.state.collectAsStateWithLifecycle()
    when (val current = state) {
        is AccountState.SignedOut -> LoginScreen(accounts, current.notice)
        AccountState.MissingProfile -> ProfileScreen(accounts)
        // Outra conta, outra navegação: nada da sessão anterior sobra na tela.
        is AccountState.Ready -> key(current) { PhupNavigation(current.repository, accounts::logout) }
    }
}
