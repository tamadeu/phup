package br.com.kobbo.phup.data

import kotlinx.serialization.Serializable

/** Silenciada até a pessoa mudar de ideia. */
const val FOREVER = Long.MAX_VALUE

enum class Vibration(val label: String) {
    Standard("Padrão do celular"),
    Short("Curta"),
    Long("Longa"),
}

/** Um som deste celular. Sem endereço, o aviso chega sem som. */
@Serializable
data class AlertSound(val uri: String, val name: String)

/** Como esta conversa avisa. Só este aparelho sabe: nem o servidor, nem a outra pessoa. */
@Serializable
data class ChatAlerts(
    val mutedUntil: Long = 0,
    /** `null` é o som de sempre. */
    val sound: AlertSound? = null,
    /** O toque das chamadas, só em conversas a dois. */
    val ringtone: AlertSound? = null,
    val vibration: Vibration = Vibration.Standard,
    /** O aviso diz só que chegou algo, sem mostrar a mensagem. */
    val hideText: Boolean = false,
) {
    fun isMuted(now: Long) = mutedUntil > now

    /** Precisa de um jeito próprio de tocar, diferente do das outras conversas. */
    val hasOwnTone get() = sound != null || vibration != Vibration.Standard

    val isCustom get() = hasOwnTone || ringtone != null || hideText

    /** Os sons escolhidos existem só neste celular, então o backup leva apenas o silêncio. */
    fun forBackup() = copy(sound = sound?.takeIf { it.uri.isEmpty() }, ringtone = ringtone?.takeIf { it.uri.isEmpty() })
}

/** O que vale para todas as conversas. */
@Serializable
data class AlertSettings(
    val onlyFavorites: Boolean = false,
    /** Com [onlyFavorites], as chamadas de quem não é favorito aparecem sem tocar. */
    val quietCalls: Boolean = false,
) {
    /** Se uma mensagem nova em [chat] merece um aviso. Silenciar vale mais que ser favorito. */
    fun allows(chat: Chat, now: Long) = !chat.alerts.isMuted(now) && (!onlyFavorites || chat.favorite)

    /** Silenciar uma pessoa não cala as chamadas dela, mas um grupo silenciado também não toca. */
    fun rings(chat: Chat, now: Long) =
        !(chat.contact.isGroup && chat.alerts.isMuted(now)) && (!onlyFavorites || !quietCalls || chat.favorite)
}
