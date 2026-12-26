package br.com.kobbo.phup.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.provider.Settings
import androidx.core.app.NotificationChannelCompat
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
import br.com.kobbo.phup.data.summary

object Notifier {
    const val CHAT_ID = "chat_id"
    private const val CHANNEL = "mensagens"
    private const val ID = 1
    private const val UNKNOWN = "geral"

    /** No lugar do id de uma conversa, abre a tela do guardião. */
    const val GUARDIAN = "guardiao"
    private const val APPROVALS = "pedidos"

    fun createChannel(context: Context) {
        val channel = NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName("Mensagens")
            .setDescription("Avisa quando alguém escreve para você")
            .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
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
        val hidden = builder(context, chat.contact.id)
            .setContentTitle("Phup")
            .setContentText(if (chat.unread == 1) "1 mensagem nova" else "${chat.unread} mensagens novas")
            .build()
        val notification = builder(context, chat.contact.id)
            .setStyle(style)
            // Com a opção de esconder conteúdo no Android, a tela bloqueada mostra só a versão sem texto.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .build()
        NotificationManagerCompat.from(context).cancel(UNKNOWN, ID)
        post(context, chat.contact.id, notification)
    }

    private fun icon(photo: String?) = photo?.let(BitmapFactory::decodeFile)?.let(IconCompat::createWithBitmap)

    /** O aviso chegou, mas não deu para buscar a mensagem. */
    fun showUnknown(context: Context) = post(
        context,
        UNKNOWN,
        builder(context, chatId = null)
            .setContentTitle("Phup")
            .setContentText("Você pode ter mensagens novas")
            .build(),
    )

    fun cancel(context: Context, chatId: String) = NotificationManagerCompat.from(context).run {
        cancel(chatId, ID)
        cancel(UNKNOWN, ID)
    }

    fun cancelAll(context: Context) {
        seenApprovals(context, 0)
        NotificationManagerCompat.from(context).cancelAll()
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

    private fun builder(context: Context, chatId: String?): NotificationCompat.Builder {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(CHAT_ID, chatId)
        val open = PendingIntent.getActivity(
            context,
            chatId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
    }

    @SuppressLint("InlinedApi") // antes do Android 13, a permissão já vem concedida
    private fun post(context: Context, tag: String, notification: android.app.Notification) {
        val manager = NotificationManagerCompat.from(context)
        val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (allowed || manager.areNotificationsEnabled()) manager.notify(tag, ID, notification)
    }
}
