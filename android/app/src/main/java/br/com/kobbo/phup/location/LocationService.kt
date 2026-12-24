package br.com.kobbo.phup.location

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import br.com.kobbo.phup.MainActivity
import br.com.kobbo.phup.PhupApp
import br.com.kobbo.phup.R
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.LiveShare
import br.com.kobbo.phup.data.Place
import br.com.kobbo.phup.push.Notifier
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val CHANNEL = "localizacao"
private const val NOTIFICATION = 3
private const val INTERVAL = 10_000L

/** Parado, basta confirmar de vez em quando que a posição ainda vale. */
private const val STILL_INTERVAL = 60_000L
private const val MOVED = 8f

fun hourOf(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

@OptIn(ExperimentalCoroutinesApi::class)
private fun PhupApp.sharing(): Flow<Pair<ChatRepository?, List<LiveShare>>> =
    repository.flatMapLatest { repository -> repository?.sharing?.map { repository to it } ?: flowOf(null to emptyList()) }

private fun List<LiveShare>.live() = filter { it.until > System.currentTimeMillis() }

/** Liga o serviço quando há uma localização em tempo real, inclusive depois de o Android encerrar o app. */
class LocationHost(private val app: PhupApp) {
    fun start(scope: CoroutineScope) {
        NotificationManagerCompat.from(app).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW).setName("Localização em tempo real").build(),
        )
        scope.launch {
            combine(app.sharing(), app.foreground) { (repository, shares), shown -> Triple(repository, shares.live(), shown) }
                .distinctUntilChanged()
                .collect { (repository, live, shown) ->
                    // O Android só deixa ler a localização se o serviço começar com o app na tela.
                    if (live.isEmpty() || !shown) return@collect
                    if (!Locator(app).allowed) {
                        repository?.stopSharing()
                        return@collect
                    }
                    try {
                        ContextCompat.startForegroundService(app, Intent(app, LocationService::class.java))
                    } catch (_: IllegalStateException) {
                        // saiu da tela neste instante: tenta de novo na volta
                    }
                }
        }
    }
}

class LocationService : Service() {
    private val scope = MainScope()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as PhupApp
        scope.launch {
            app.sharing().collectLatest { (repository, shares) ->
                if (repository != null) follow(repository, shares)
                finish()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        show(shown ?: notification(null, emptyList()))
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Volta quando o último tempo acaba. A cada mudança em [shares], recomeça. */
    private suspend fun follow(repository: ChatRepository, shares: List<LiveShare>) = coroutineScope {
        val end = shares.live().maxOfOrNull { it.until } ?: return@coroutineScope
        show(notification(repository, shares.live()))
        val updates = launch {
            Locator(this@LocationService).updates(INTERVAL).collect { place ->
                val last = sent
                val still = last != null && place.distanceTo(last) < MOVED
                if (still && place.at - last!!.at < STILL_INTERVAL) return@collect
                try {
                    repository.updateLocation(place)
                    sent = place
                } catch (_: IOException) {
                    // sem rede: a próxima leitura leva a posição mais nova
                }
            }
        }
        while (System.currentTimeMillis() < end) {
            delay((end - System.currentTimeMillis()).coerceIn(1, 30_000))
            if (shares.live().size != shares.size) show(notification(repository, shares.live()))
        }
        updates.cancel()
    }

    private var sent: Place? = null

    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private var shown: Notification? = null

    private fun show(notification: Notification) {
        shown = notification
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION, notification, type)
        } catch (_: SecurityException) {
            stopSelf() // a permissão foi retirada
        } catch (_: IllegalStateException) {
            stopSelf()
        }
    }

    private fun notification(repository: ChatRepository?, shares: List<LiveShare>): Notification {
        val unchanging = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(Notifier.CHAT_ID, shares.singleOrNull()?.chatId)
        val stop = PendingIntent.getBroadcast(this, 0, Intent(this, StopSharingReceiver::class.java), unchanging)
        val names = repository?.chats?.value.orEmpty().filter { chat -> shares.any { it.chatId == chat.contact.id } }.map { it.contact.name }
        val text = when {
            names.isEmpty() -> "Tempo real ligado"
            names.size == 1 -> "Para ${names.single()}, até ${hourOf(shares.maxOf { it.until })}"
            else -> "Em ${names.size} conversas, até ${hourOf(shares.maxOf { it.until })}"
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.brand))
            .setContentTitle("Mostrando sua localização")
            .setContentText(text)
            .setContentIntent(PendingIntent.getActivity(this, NOTIFICATION, open, unchanging))
            .addAction(0, "Parar", stop)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}

/** Parar pelo aviso. */
class StopSharingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as PhupApp
        app.scope.launch { app.repository.first()?.stopSharing() }
    }
}
