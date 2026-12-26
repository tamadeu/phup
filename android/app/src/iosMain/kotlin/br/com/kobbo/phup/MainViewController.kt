package br.com.kobbo.phup

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.FakeChatRepository
import br.com.kobbo.phup.ui.AlertsScreen
import br.com.kobbo.phup.ui.AppearanceScreen
import br.com.kobbo.phup.ui.ChatAlertsScreen
import br.com.kobbo.phup.ui.HomeScreen
import br.com.kobbo.phup.ui.MomentScreen
import br.com.kobbo.phup.ui.Notices
import br.com.kobbo.phup.ui.PhupTheme
import br.com.kobbo.phup.ui.Preferences
import br.com.kobbo.phup.ui.ThemeSettings
import br.com.kobbo.phup.ui.notReady
import br.com.kobbo.phup.ui.rememberPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.UIKit.UIViewController

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private val theme by lazy { ThemeSettings(Preferences("aparencia")) }

/** Ainda com dados fictícios: a conta, as mensagens e a conversa chegam nas próximas etapas. */
private val repository by lazy { FakeChatRepository(scope) }

/** A tela que o app do iPhone mostra. */
fun MainViewController(): UIViewController = ComposeUIViewController {
    PhupTheme(theme) {
        Box(Modifier.fillMaxSize()) {
            Screens()
            Notices()
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Screens() {
    val platform = rememberPlatform()
    val scheme by theme.scheme.collectAsStateWithLifecycle()
    var choosingColors by remember { mutableStateOf(false) }
    var moment by remember { mutableStateOf<String?>(null) }
    var alerts by remember { mutableStateOf(false) }
    var alertsOf by remember { mutableStateOf<String?>(null) }
    BackHandler(choosingColors) { choosingColors = false }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        repository.saveAlertSettings(br.com.kobbo.phup.data.AlertSettings(onlyFavorites = true))
        alerts = true
        kotlinx.coroutines.delay(25_000)
        alertsOf = "mae"
    }
    BackHandler(alerts || alertsOf != null) { if (alertsOf != null) alertsOf = null else alerts = false }

    HomeScreen(
        repository = repository,
        onOpenChat = { platform.notReady() },
        onCall = { _, _ -> platform.notReady() },
        scheme = scheme,
        onAppearance = { choosingColors = true },
        onBackup = { platform.notReady() },
        onGuardian = { platform.notReady() },
        onPrivacy = { platform.notReady() },
        onNewGroup = { platform.notReady() },
        onLogout = null,
        onEditList = { _, _ -> platform.notReady() },
        onOpenMoment = { moment = it },
        onAlerts = { if (it == null) alerts = true else alertsOf = it },
    )
    if (choosingColors) AppearanceScreen(theme) { choosingColors = false }
    if (alerts) AlertsScreen(repository, onBack = { alerts = false }, onChat = { alertsOf = it })
    alertsOf?.let { ChatAlertsScreen(repository, it) { alertsOf = null } }
    moment?.let { MomentScreen(repository, it) { moment = null } }
}
