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
    fun sendFile(chatId: String, draft: FileDraft, caption: String)
    fun markRead(chatId: String)
    fun onTyping(chatId: String)

    /** Números para as duas pessoas compararem. `null` enquanto a conversa não tem chaves. */
    fun securityCode(chatId: String): String?

    /**
     * Busca as mensagens com o app fechado e devolve as conversas que receberam alguma.
     * Falha com [java.io.IOException] se não houver rede.
     */
    suspend fun fetch(): List<Chat>

    /** Abre a conversa consigo, que só existe neste aparelho, e devolve o id dela. */
    fun openSelfChat(): String

    /** Devolve o id da conversa. */
    suspend fun startChat(username: String): String
}
