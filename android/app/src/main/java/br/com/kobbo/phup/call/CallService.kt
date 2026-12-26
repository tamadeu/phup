package br.com.kobbo.phup.call

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import br.com.kobbo.phup.PhupApp
import br.com.kobbo.phup.R
import br.com.kobbo.phup.push.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val INCOMING = "chamadas"
private const val ONGOING = "chamada_em_andamento"
private const val NOTIFICATION = 2

/** Liga a chamada em andamento ao Android: som, aviso, tela e o processo vivo com o app fechado. */
class CallHost(private val app: PhupApp, private val center: CallCenter) {
    private val audio = CallAudio(app, onHeadset = { center.speaker(false) })

    fun start(scope: CoroutineScope) {
        val manager = NotificationManagerCompat.from(app)
        // O toque é do app, para parar no instante em que alguém atende.
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(INCOMING, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName("Chamadas recebidas").setSound(null, null).setVibrationEnabled(false).build(),
        )
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(ONGOING, NotificationManagerCompat.IMPORTANCE_LOW).setName("Chamada em andamento").build(),
        )
        scope.launch(Dispatchers.Main) {
            var shown: String? = null
            center.state.collect { call ->
                val audible = app.inForeground || manager.areNotificationsEnabled()
                audio.follow(call, audible && (call == null || rings(app, call)), call?.let { chatOf(app, it) }?.alerts?.ringtone?.uri)
                if (call != null && call.live && call.id != shown) {
                    shown = call.id
                    startService(call)
                    if (!call.outgoing && app.inForeground) app.startActivity(CallActivity.show(app))
                }
            }
        }
        scope.launch { announceOthers() }
    }

    private fun startService(call: CallState) {
        try {
            ContextCompat.startForegroundService(app, Intent(app, CallService::class.java))
        } catch (_: IllegalStateException) {
            // O Android não deixou abrir o serviço a partir do segundo plano: o aviso sozinho ainda permite atender.
            // Sem tocar não há aviso que ele aceite aqui, e a chamada fica só como perdida.
            if (rings(app, call)) notify(app, call)
        }
    }

    /** Durante a chamada o app segue conectado, e então o servidor não acorda o aparelho para avisar das mensagens. */
    private suspend fun announceOthers() {
        combine(center.state.map { it != null }.distinctUntilChanged(), app.repository) { busy, repository -> repository.takeIf { busy } }
            .distinctUntilChanged()
            .collectLatest { repository ->
                if (repository == null) return@collectLatest
                val known = repository.chats.value.associate { it.contact.id to it.unread }.toMutableMap()
                repository.chats.collect { chats ->
                    for (chat in chats) {
                        val news = chat.unread > (known[chat.contact.id] ?: 0) && (!app.inForeground || app.onlyCallWindow)
                        if (news && repository.alertSettings.value.allows(chat, System.currentTimeMillis())) Notifier.show(app, chat)
                        known[chat.contact.id] = chat.unread
                    }
                }
            }
    }
}

private fun chatOf(app: PhupApp, call: CallState) = app.currentRepository?.chats?.value?.find { it.contact.id == call.contact.id }

/** Falso quando a pessoa só quer ouvir os favoritos ou silenciou o grupo: a chamada aparece, mas não toca. */
private fun rings(app: PhupApp, call: CallState): Boolean {
    val chat = chatOf(app, call) ?: return true
    return call.outgoing || app.currentRepository?.alertSettings?.value?.rings(chat, System.currentTimeMillis()) != false
}

class CallService : Service() {
    private val scope = MainScope()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as PhupApp
        scope.launch {
            // O próprio aviso muda quando o app sai da tela.
            combine(app.calls.state, app.foreground) { call, _ -> call }.collect { call ->
                if (call != null) show(call)
                if (call == null) {
                    ServiceCompat.stopForeground(this@CallService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // O Android exige o aviso mesmo que a chamada já tenha acabado.
        val call = (application as PhupApp).calls.state.value
        show(call)
        if (call == null) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun show(call: CallState?) {
        val notification = notification(this, call)
        val phone = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL else 0
        val talking = call != null && call.live && call.phase != Phase.Incoming &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val microphone = if (talking && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION, notification, phone or microphone)
        } catch (_: SecurityException) {
            ServiceCompat.startForeground(this, NOTIFICATION, notification, phone)
        }
    }
}

/** Recusar ou desligar pelo aviso. */
class HangUpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as PhupApp).calls.hangUp()
    }
}

@SuppressLint("MissingPermission") // sem a permissão, o Android só não mostra
private fun notify(app: PhupApp, call: CallState) = NotificationManagerCompat.from(app).notify(NOTIFICATION, notification(app, call))

private fun notification(context: Context, call: CallState?): Notification {
    val app = context.applicationContext as PhupApp
    val unchanging = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    val open = PendingIntent.getActivity(context, 0, CallActivity.show(context), unchanging)
    val calling = call?.phase == Phase.Incoming
    val alerting = call != null && calling && !app.inForeground && rings(app, call)
    val builder = NotificationCompat.Builder(context, if (alerting) INCOMING else ONGOING)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(ContextCompat.getColor(context, R.color.brand))
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setContentIntent(open)
        .setOngoing(true)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
    if (call == null || !call.live) return builder.setContentTitle("Chamada encerrada").build()

    val photo = call.contact.photo?.let(BitmapFactory::decodeFile)?.let(IconCompat::createWithBitmap)
    val person = Person.Builder().setName(call.contact.name).setIcon(photo).setImportant(true).build()
    val hangUp = PendingIntent.getBroadcast(context, 0, Intent(context, HangUpReceiver::class.java), unchanging)
    if (calling) {
        val answer = PendingIntent.getActivity(context, 1, CallActivity.answer(context), unchanging)
        builder.setStyle(NotificationCompat.CallStyle.forIncomingCall(person, hangUp, answer).setIsVideo(call.video))
            .setContentText(call.status())
            .setPriority(NotificationCompat.PRIORITY_MAX)
        // Com a tela bloqueada, abre a chamada direto.
        if (alerting) builder.setFullScreenIntent(open, true)
    } else {
        builder.setStyle(NotificationCompat.CallStyle.forOngoingCall(person, hangUp).setIsVideo(call.video)).setContentText(call.status())
        call.activeSince?.let { builder.setWhen(it).setUsesChronometer(true).setShowWhen(true) }
    }
    return builder.build()
}
