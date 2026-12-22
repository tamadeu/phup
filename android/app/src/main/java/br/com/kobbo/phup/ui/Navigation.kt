package br.com.kobbo.phup.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import br.com.kobbo.phup.data.ChatRepository

@Composable
fun PhupNavigation(repository: ChatRepository, onLogout: (() -> Unit)?) {
    val nav = rememberNavController()
    val openChat = { id: String -> nav.navigate("chat/$id") { launchSingleTop = true } }
    val context = LocalContext.current
    // Chamadas de verdade ficam para a etapa 5.
    val openCall = { id: String ->
        if (repository.demo) nav.navigate("call/$id") { launchSingleTop = true } else context.notReady()
    }

    NavHost(nav, startDestination = "home") {
        composable("home") {
            HomeScreen(
                repository = repository,
                onOpenChat = openChat,
                onCall = openCall,
                onLogout = onLogout,
                onOpenMoment = { nav.navigate("moment/$it") { launchSingleTop = true } },
            )
        }
        composable("chat/{id}") { entry ->
            ChatScreen(repository, entry.arguments?.getString("id").orEmpty(), nav::popBackStack, openCall)
        }
        composable("call/{id}") { entry ->
            CallScreen(repository, entry.arguments?.getString("id").orEmpty(), nav::popBackStack)
        }
        composable("moment/{index}", listOf(navArgument("index") { type = NavType.IntType })) { entry ->
            MomentScreen(repository.moments[entry.arguments?.getInt("index") ?: 0], nav::popBackStack)
        }
    }
}
