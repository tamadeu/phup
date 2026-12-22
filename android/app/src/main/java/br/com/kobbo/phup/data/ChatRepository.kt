package br.com.kobbo.phup.data

import kotlinx.coroutines.flow.StateFlow

interface ChatRepository {
    /** Dados fictícios: libera as telas que ainda não têm servidor. */
    val demo: Boolean
    val me: Profile
    val chats: StateFlow<List<Chat>>

    /** Ids das conversas em que a outra pessoa está digitando. */
    val typing: StateFlow<Set<String>>

    val calls: List<Call>
    val moments: List<Moment>

    fun send(chatId: String, text: String)
    fun markRead(chatId: String)
    fun onTyping(chatId: String)

    /** Números para as duas pessoas compararem. `null` enquanto a conversa não tem chaves. */
    fun securityCode(chatId: String): String?

    /** Devolve o id da conversa. */
    suspend fun startChat(username: String): String
}
