package br.com.kobbo.phup.push

import br.com.kobbo.phup.PhupApp
import br.com.kobbo.phup.data.AccountState
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Acordado pelo Firebase, que só diz que chegou algo. A mensagem vem do nosso servidor,
 * cifrada, e é aberta aqui.
 */
class WakeService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        (application as PhupApp).pushToken.value = token
    }

    // Roda fora da tela, e o Android dá uns 20 segundos para terminar.
    override fun onMessageReceived(message: RemoteMessage) {
        val app = application as PhupApp
        if (app.inForeground) return
        val account = app.accounts?.state?.value as? AccountState.Ready ?: return
        val chats = runBlocking {
            withTimeoutOrNull(15_000) {
                try {
                    account.repository.fetch()
                } catch (_: IOException) {
                    null
                }
            }
        }
        // Pode ser um pedido para o guardião, que não é uma mensagem.
        val asked = runBlocking {
            withTimeoutOrNull(4_000) {
                try {
                    account.repository.guardianship?.refresh()?.pending
                } catch (_: IOException) {
                    null
                }
            }
        }
        if (asked != null && !app.inForeground) Notifier.showApprovals(app, asked)
        if (app.inForeground) return
        val settings = account.repository.alertSettings.value
        if (chats == null) {
            Notifier.showUnknown(app, quiet = settings.onlyFavorites)
            return
        }
        val now = System.currentTimeMillis()
        val (loud, quiet) = chats.partition { settings.allows(it, now) }
        loud.forEach { Notifier.show(app, it) }
        if (quiet.isNotEmpty()) {
            Notifier.showQuiet(app, account.repository.chats.value.filterNot { settings.allows(it, now) }.sumOf { it.unread })
        }
    }
}
