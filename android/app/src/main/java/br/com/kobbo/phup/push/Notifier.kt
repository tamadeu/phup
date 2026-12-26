package br.com.kobbo.phup.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.IconCompat
import br.com.kobbo.phup.MainActivity
import br.com.kobbo.phup.R
import br.com.kobbo.phup.data.CallOutcome
import br.com.kobbo.phup.data.Chat
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.Vibration
import br.com.kobbo.phup.data.summary
import br.com.kobbo.phup.ui.GUARDIAN_NOTICE

object Notifier {
    const val CHAT_ID = "chat_id"
    private const val CHANNEL = "mensagens"
    private const val ID = 1
    private const val UNKNOWN = "geral"

    /** No lugar do id de uma conversa, abre a tela do guardião. */
    const val GUARDIAN = GUARDIAN_NOTICE
    private const val APPROVALS = "pedidos"

    /** Sem som nem ícone na barra: só aparece para quem abre a lista de avisos. */
    private const val QUIET = "silenciadas"
    private const val CUSTOM = "conversas"

    fun createChannel(context: Context) {
        val channel = NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName("Mensagens")
            .setDescription("Avisa quando alguém escreve para você")
            .build()
        val quiet = NotificationChannelCompat.Builder(QUIET, NotificationManagerCompat.IMPORTANCE_MIN)
            .setName("Conversas silenciadas")
            .setDescription("Conta, sem som, as mensagens das conversas que não avisam")
            .setShowBadge(false)
            .build()
        NotificationManagerCompat.from(context).createNotificationChannelsCompat(listOf(channel, quiet))
    }

    private fun channelsOf(chatId: String) = "conversa:$chatId:"

    /**
     * O canal que toca do jeito escolhido para esta conversa. O Android não deixa o app mudar o som de um canal
     * que já existe, então cada combinação tem o seu, e o anterior sai.
     */
    private fun channelOf(context: Context, chat: Chat): String {
        val manager = NotificationManagerCompat.from(context)
        val prefix = channelsOf(chat.contact.id)
        val alerts = chat.alerts
        val id = if (alerts.hasOwnTone) prefix + "${alerts.vibration}/${alerts.sound?.uri}".hashCode().toUInt().toString(16) else CHANNEL
        manager.notificationChannelsCompat.filter { it.id.startsWith(prefix) && it.id != id }.forEach { manager.deleteNotificationChannel(it.id) }
        if (id == CHANNEL) return id

        manager.createNotificationChannelGroup(NotificationChannelGroupCompat.Builder(CUSTOM).setName("Conversas personalizadas").build())
        fun channel(sound: Uri?) = NotificationChannelCompat.Builder(id, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(chat.contact.name)
            .setGroup(CUSTOM)
            .setSound(sound, Notification.AUDIO_ATTRIBUTES_DEFAULT)
            .apply {
                when (alerts.vibration) {
                    Vibration.Standard -> Unit
                    Vibration.Short -> setVibrationEnabled(true).setVibrationPattern(longArrayOf(0, 120))
                    Vibration.Long -> setVibrationEnabled(true).setVibrationPattern(longArrayOf(0, 700, 250, 700))
                }
            }
            .build()
        val chosen = alerts.sound
        val sound = if (chosen == null) Settings.System.DEFAULT_NOTIFICATION_URI else chosen.uri.takeIf { it.isNotEmpty() }?.let(Uri::parse)
        try {
            manager.createNotificationChannel(channel(sound))
        } catch (_: SecurityException) {
            manager.createNotificationChannel(channel(Settings.System.DEFAULT_NOTIFICATION_URI)) // som que o app não pode usar
        }
        return id
    }

    /** Uma notificação por conversa, com as mensagens ainda não lidas. */
    fun show(context: Context, chat: Chat) {
        val person = Person.Builder().setName(chat.contact.name).setKey(chat.contact.id).setIcon(icon(chat.contact.photo)).build()
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("Você").build())
        if (chat.contact.isGroup) style.setConversationTitle(chat.contact.name).setGroupConversation(true)
        chat.messages
            .filter { !it.mine && it.content !is Content.Notice && it.content !is Content.Erased }
            .filter { (it.content as? Content.Call)?.outcome.let { end -> end == null || end == CallOutcome.Missed } }
            .takeLast(chat.unread.coerceAtMost(6))
            .forEach {
                val author = it.author?.let { name -> 
                    val photo = chat.group?.members?.find { member -> member.name == name }?.photo
                    Person.Builder().setName(name).setKey(name).setIcon(icon(photo)).build()
                }
                style.addMessage(it.content.summary(), it.sentAt, author ?: person)
            }
        val channel = channelOf(context, chat)
        val count = if (chat.unread == 1) "1 mensagem nova" else "${chat.unread} mensagens novas"
        val hidden = builder(context, chat.contact.id, channel).setContentTitle("Phup").setContentText(count).build()
        val notification = builder(context, chat.contact.id, channel)
            .apply { if (chat.alerts.hideText) setContentTitle(chat.contact.name).setContentText(count) else setStyle(style) }
            // Com a opção de esconder conteúdo no Android, a tela bloqueada mostra só a versão sem texto.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .build()
        NotificationManagerCompat.from(context).cancel(UNKNOWN, ID)
        post(context, chat.contact.id, notification)
    }

    private fun icon(photo: String?) = photo?.let(BitmapFactory::decodeFile)?.let(IconCompat::createWithBitmap)

    /** O aviso chegou, mas não deu para buscar a mensagem. */
    fun showUnknown(context: Context, quiet: Boolean) = post(
        context,
        UNKNOWN,
        builder(context, chatId = null, if (quiet) QUIET else CHANNEL)
            .setContentTitle("Phup")
            .setContentText("Você pode ter mensagens novas")
            .build(),
    )

    /**
     * Um aviso só, discreto, para tudo o que chegou em conversas que não avisam. Se nada aparecesse, o Google
     * passaria a atrasar as mensagens deste aparelho, e com elas as chamadas e os favoritos.
     */
    fun showQuiet(context: Context, unread: Int) = post(
        context,
        QUIET,
        builder(context, chatId = null, QUIET)
            .setContentTitle("Conversas silenciadas")
            .setContentText(if (unread == 1) "1 mensagem nova" else "$unread mensagens novas")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build(),
    )

    fun cancel(context: Context, chatId: String) = NotificationManagerCompat.from(context).run {
        cancel(chatId, ID)
        cancel(QUIET, ID)
        cancel(UNKNOWN, ID)
    }

    fun cancelAll(context: Context) {
        seenApprovals(context, 0)
        NotificationManagerCompat.from(context).run {
            cancelAll()
            // Leva junto os canais das conversas, que têm o nome de cada uma.
            deleteNotificationChannelGroup(CUSTOM)
        }
    }

    /** Avisa o guardião só quando os pedidos aumentam, e não a cada mensagem que chega. */
    fun showApprovals(context: Context, pending: Int) {
        if (pending <= seenApprovals(context, pending)) return
        val notification = builder(context, GUARDIAN)
            .setContentTitle("Guardião")
            .setContentText(if (pending == 1) "Há 1 pedido esperando a sua aprovação" else "Há $pending pedidos esperando a sua aprovação")
            .build()
        post(context, GUARDIAN, notification)
    }

    /** Guarda quantos pedidos a pessoa já conhece e devolve quantos ela conhecia. */
    fun seenApprovals(context: Context, pending: Int): Int {
        if (pending == 0) NotificationManagerCompat.from(context).cancel(GUARDIAN, ID)
        val preferences = context.getSharedPreferences("avisos", Context.MODE_PRIVATE)
        val before = preferences.getInt(APPROVALS, 0)
        if (before != pending) preferences.edit { putInt(APPROVALS, pending) }
        return before
    }

    fun openSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        context.startActivity(intent)
    }

    private fun builder(context: Context, chatId: String?, channel: String = CHANNEL): NotificationCompat.Builder {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(CHAT_ID, chatId)
        val open = PendingIntent.getActivity(
            context,
            chatId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
    }

    @SuppressLint("InlinedApi") // antes do Android 13, a permissão já vem concedida
    private fun post(context: Context, tag: String, notification: Notification) {
        val manager = NotificationManagerCompat.from(context)
        val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (allowed || manager.areNotificationsEnabled()) manager.notify(tag, ID, notification)
    }
}
