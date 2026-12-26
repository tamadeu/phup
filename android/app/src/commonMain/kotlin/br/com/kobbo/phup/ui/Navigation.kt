package br.com.kobbo.phup.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.savedstate.read
import br.com.kobbo.phup.call.OngoingCall
import br.com.kobbo.phup.data.ChatRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** No lugar do id de uma conversa: o aviso leva à tela do guardião. */
const val GUARDIAN_NOTICE = "guardiao"

private fun NavBackStackEntry.text(name: String): String? = arguments?.read { getStringOrNull(name) }

@Composable
fun PhupNavigation(
    repository: ChatRepository,
    settings: ThemeSettings,
    requestedChat: MutableStateFlow<String?>,
    requestedPerson: MutableStateFlow<String?>,
    /** As chamadas em andamento nos grupos. */
    ongoing: StateFlow<Map<String, OngoingCall>>,
    onCall: (chatId: String, video: Boolean) -> Unit,
    /** A chamada de faz de conta da demonstração. */
    demoCall: @Composable (chatId: String, onEnd: () -> Unit) -> Unit,
    onLogout: (() -> Unit)?,
    onDeleteAccount: (suspend () -> Unit)?,
) {
    val nav = rememberNavController()
    val openChat = { id: String -> nav.navigate("chat/$id") { launchSingleTop = true } }
    val openAlerts = { id: String -> nav.navigate("alerts/$id") { launchSingleTop = true } }
    val openCall = { id: String, video: Boolean ->
        if (repository.demo) nav.navigate("call/$id") { launchSingleTop = true } else onCall(id, video)
    }

    val scheme by settings.scheme.collectAsStateWithLifecycle()
    val requested by requestedChat.collectAsStateWithLifecycle()

    NavHost(nav, startDestination = "home") {
        composable("home") {
            HomeScreen(
                repository = repository,
                onOpenChat = openChat,
                onCall = openCall,
                scheme = scheme,
                onAppearance = { nav.navigate("appearance") { launchSingleTop = true } },
                onBackup = { nav.navigate("backup") { launchSingleTop = true } },
                onGuardian = { nav.navigate("guardian") { launchSingleTop = true } },
                onPrivacy = { nav.navigate("privacy") { launchSingleTop = true } },
                onNewGroup = { nav.navigate("group/new") { launchSingleTop = true } },
                onMyCode = { nav.navigate("code") { launchSingleTop = true } },
                onScan = { nav.navigate("scan") { launchSingleTop = true } },
                onLogout = onLogout,
                onEditList = { id, chat -> nav.navigate("list/${id ?: "nova"}?chat=${chat ?: "-"}") { launchSingleTop = true } },
                onOpenMoment = { nav.navigate("moment/$it") { launchSingleTop = true } },
                onAlerts = { id -> if (id == null) nav.navigate("alerts") { launchSingleTop = true } else openAlerts(id) },
            )
        }
        composable("list/{id}?chat={chat}") { entry ->
            ListScreen(
                repository,
                entry.text("id")?.takeIf { it != "nova" },
                entry.text("chat")?.takeIf { it != "-" },
                nav::popBackStack,
            )
        }
        composable("code") {
            val me by repository.me.collectAsStateWithLifecycle()
            MyCodeScreen(me, nav::popBackStack) { nav.navigate("scan") { launchSingleTop = true } }
        }
        composable("scan") {
            ScanScreen(repository::startChat, nav::popBackStack) { nav.navigate("chat/$it") { popUpTo("home") } }
        }
        composable("alerts") { AlertsScreen(repository, nav::popBackStack, openAlerts) }
        composable("alerts/{id}") { entry ->
            ChatAlertsScreen(repository, entry.text("id").orEmpty(), nav::popBackStack)
        }
        composable("privacy") { PrivacyScreen(repository, nav::popBackStack, onDeleteAccount) }
        repository.guardianship?.let { guardianship ->
            composable("guardian") {
                GuardianScreen(
                    guardianship, nav::popBackStack,
                    onAge = { nav.navigate("age") { launchSingleTop = true } },
                    onWard = { nav.navigate("ward/$it") { launchSingleTop = true } },
                )
            }
            composable("age") { AgeScreen(guardianship, nav::popBackStack) }
            composable("ward/{id}") { entry ->
                WardScreen(guardianship, entry.text("id").orEmpty(), nav::popBackStack)
            }
        }
        composable("appearance") { AppearanceScreen(settings, nav::popBackStack) }
        composable("chat/{id}") { entry ->
            val id = entry.text("id").orEmpty()
            ChatScreen(
                repository, id, nav::popBackStack, openCall,
                onMap = { nav.navigate("map/$id/$it") { launchSingleTop = true } },
                ongoing = ongoing,
            ) {
                val group = repository.chats.value.any { it.contact.id == id && it.contact.isGroup }
                nav.navigate(if (group) "group/$id" else "contact/$id") { launchSingleTop = true }
            }
        }
        composable("map/{id}/{message}") { entry ->
            MapScreen(
                repository,
                entry.text("id").orEmpty(),
                entry.text("message").orEmpty(),
                nav::popBackStack,
            )
        }
        composable("contact/{id}") { entry ->
            val id = entry.text("id").orEmpty()
            ContactScreen(
                repository = repository,
                chatId = id,
                onBack = nav::popBackStack,
                onOpenChat = { nav.navigate("chat/$it") { popUpTo("home") } },
                onCall = { video -> openCall(id, video) },
                onAlerts = { openAlerts(id) },
                onClear = {
                    nav.popBackStack("home", inclusive = false)
                    repository.clearChat(id)
                },
            )
        }
        composable("backup") {
            BackupScreen(repository, nav::popBackStack) { nav.navigate("restore") { launchSingleTop = true } }
        }
        composable("restore") { RestoreScreen(repository, nav::popBackStack) }
        composable("group/new") {
            NewGroupScreen(repository, nav::popBackStack) { nav.navigate("chat/$it") { popUpTo("home") } }
        }
        composable("group/{id}") { entry ->
            val id = entry.text("id").orEmpty()
            GroupInfoScreen(
                repository = repository,
                chatId = id,
                onBack = nav::popBackStack,
                onAlerts = { openAlerts(id) },
                onAdd = { nav.navigate("group/$id/add") { launchSingleTop = true } },
                onOpenChat = { nav.navigate("chat/$it") { popUpTo("home") } },
            )
        }
        composable("group/{id}/add") { entry ->
            AddPeopleScreen(repository, entry.text("id").orEmpty(), nav::popBackStack)
        }
        composable("call/{id}") { entry ->
            demoCall(entry.text("id").orEmpty()) { nav.popBackStack() }
        }
        composable("moment/{id}") { entry ->
            MomentScreen(repository, entry.text("id").orEmpty()) { nav.popBackStack("home", inclusive = false) }
        }
    }

    val backup by repository.backup.collectAsStateWithLifecycle()
    LaunchedEffect(backup.offer) {
        if (backup.offer) nav.navigate("restore") { launchSingleTop = true }
    }

    // Quem precisa de um guardião não conversa sem ele: a tela que resolve isso abre sozinha.
    val guardian = repository.guardianship?.state?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(guardian?.needsGuardian) {
        if (guardian?.needsGuardian == true) nav.navigate("guardian") { launchSingleTop = true }
    }

    val person by requestedPerson.collectAsStateWithLifecycle()
    person?.takeIf { !repository.demo }?.let { username ->
        key(username) {
            OpenPersonDialog(username, repository::startChat, onDismiss = { requestedPerson.value = null }) {
                requestedPerson.value = null
                nav.navigate("chat/$it") { popUpTo("home") }
            }
        }
    }

    // Depois do NavHost, que precisa existir para a navegação funcionar.
    LaunchedEffect(requested) {
        val id = requested ?: return@LaunchedEffect
        requestedChat.value = null
        if (id == GUARDIAN_NOTICE) {
            if (repository.guardianship != null) nav.navigate("guardian") { launchSingleTop = true }
            return@LaunchedEffect
        }
        if (repository.chats.value.none { it.contact.id == id }) return@LaunchedEffect
        nav.navigate("chat/$id") {
            popUpTo("home")
            launchSingleTop = true
        }
    }
}
