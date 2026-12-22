package br.com.kobbo.phup.data

import androidx.annotation.DrawableRes

data class Contact(
    val id: String,
    val name: String,
    @param:DrawableRes val avatar: Int,
    val isGroup: Boolean = false,
)

sealed interface Content {
    data class Text(val text: String) : Content
    data class Audio(val duration: String) : Content
    data class Photo(@param:DrawableRes val image: Int, val caption: String) : Content
}

enum class Delivery { Delivered, Read }

data class Message(
    val id: Long,
    val content: Content,
    val time: String,
    val mine: Boolean = false,
    val delivery: Delivery = Delivery.Delivered,
    /** Nome de quem escreveu, só em grupos. */
    val author: String? = null,
    val replyTo: Reply? = null,
)

data class Reply(val author: String, val text: String)

data class Chat(
    val contact: Contact,
    val messages: List<Message>,
    val listTime: String,
    val unread: Int = 0,
) {
    val preview: String
        get() {
            val last = messages.lastOrNull() ?: return ""
            val body = last.content.summary()
            return if (last.author != null) "${last.author}: $body" else body
        }
}

fun Content.summary(): String = when (this) {
    is Content.Text -> text
    is Content.Audio -> "Áudio, $duration"
    is Content.Photo -> caption.ifBlank { "Foto" }
}

enum class CallDirection(val label: String) {
    Incoming("Recebida"),
    Outgoing("Feita"),
    Missed("Perdida"),
}

data class Call(
    val contact: Contact,
    val direction: CallDirection,
    val time: String,
    val video: Boolean = false,
)

data class Moment(val contact: Contact, @param:DrawableRes val image: Int, val age: String, val height: Int)
