package br.com.kobbo.phup.data

import kotlinx.serialization.Serializable

/** Quantas conversas cabem fixadas no topo. */
const val MAX_PINNED = 3
const val MAX_LISTS = 20
const val MAX_LIST_NAME = 30

/** Uma lista que a pessoa criou para organizar as conversas. Ninguém mais fica sabendo dela. */
@Serializable
data class ChatList(
    val id: String,
    val name: String,
    /** Ids das conversas. Uma conversa apagada continua aqui e volta para a lista se alguém escrever de novo. */
    val chats: Set<String> = emptySet(),
)

/** O contato da agenda do celular que esta pessoa é. Só o nome é copiado: o resto continua na agenda. */
@Serializable
data class PhoneContact(val uri: String, val name: String)

/** As listas daqui mandam; do backup vêm as que faltam e as conversas que faltam em cada uma. */
fun mergeLists(here: List<ChatList>, saved: List<ChatList>): List<ChatList> {
    val merged = here.map { list -> list.copy(chats = list.chats + saved.find { it.id == list.id }?.chats.orEmpty()) }
    return (merged + saved.filter { old -> here.none { it.id == old.id } }).take(MAX_LISTS)
}

/** O mesmo, com o nome que a pessoa deu na agenda a cada um. Só serve para mostrar: nada disto sai do aparelho. */
fun StoredChat.named(names: Map<String, String>): StoredChat = if (names.isEmpty()) this else copy(
    peer = peer?.let { it.copy(name = names[it.id] ?: it.name) },
    members = members.map { it.copy(name = names[it.id] ?: it.name) },
)
