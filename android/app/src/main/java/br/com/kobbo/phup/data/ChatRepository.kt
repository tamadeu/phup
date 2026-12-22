package br.com.kobbo.phup.data

import kotlinx.coroutines.flow.StateFlow

interface ChatRepository {
    val chats: StateFlow<List<Chat>>

    /** Ids das conversas em que a outra pessoa está digitando. */
    val typing: StateFlow<Set<String>>

    val calls: List<Call>
    val moments: List<Moment>

    fun send(chatId: String, text: String)
    fun markRead(chatId: String)
}
