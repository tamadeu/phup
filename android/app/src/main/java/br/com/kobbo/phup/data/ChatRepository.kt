package br.com.kobbo.phup.data

import kotlinx.coroutines.flow.StateFlow

const val MAX_TITLE = 50

interface ChatRepository {
    /** Dados fictícios: libera as telas que ainda não têm servidor. */
    val demo: Boolean
    val me: Profile
    val chats: StateFlow<List<Chat>>

    /** Quem está digitando, por conversa, em um texto pronto para mostrar. */
    val typing: StateFlow<Map<String, String>>

    val calls: List<Call>
    val moments: List<Moment>

    fun send(chatId: String, text: String)
    fun sendFile(chatId: String, draft: FileDraft, caption: String)
    fun markRead(chatId: String)
    fun onTyping(chatId: String)

    /** Números para as duas pessoas compararem. `null` enquanto não há chaves de [userId], necessário só em grupos. */
    fun securityCode(chatId: String, userId: String? = null): String?

    /**
     * Busca as mensagens com o app fechado e devolve as conversas que receberam alguma.
     * Falha com [java.io.IOException] se não houver rede.
     */
    suspend fun fetch(): List<Chat>

    /** Abre a conversa consigo, que só existe neste aparelho, e devolve o id dela. */
    fun openSelfChat(): String

    /** Devolve o id da conversa. */
    suspend fun startChat(username: String): String

    // Grupos

    /** Devolve o id da conversa. */
    suspend fun createGroup(title: String, usernames: List<String>): String
    suspend fun addMembers(chatId: String, usernames: List<String>)
    suspend fun removeMember(chatId: String, userId: String)
    suspend fun makeAdmin(chatId: String, userId: String)
    suspend fun leaveGroup(chatId: String)
    fun renameGroup(chatId: String, title: String)
}
