package br.com.kobbo.phup.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

const val MAX_TITLE = 50

/** Fotos de perfil e de grupo viajam dentro de uma mensagem, que o servidor limita a 24 KB. */
const val MAX_PORTRAIT = 15_000

enum class CallStep { Offer, Answer, End }

/** Um passo de uma chamada, já aberto. */
class CallSignal(val chatId: String, val step: CallStep, val note: CallNote, /** Lugar na fila do servidor. */ val serverId: Long = 0)

/** Um passo de uma chamada em grupo, já aberto. */
class RoomSignal(
    val chatId: String,
    /** Id de quem enviou, conferido pela criptografia. */
    val from: String,
    val note: RoomNote,
    val serverId: Long = 0,
    val sentAt: Long = 0,
    /** Um convite antigo, ou de uma chamada que já acabou: não toca. */
    val late: Boolean = false,
)

interface ChatRepository {
    /** Dados fictícios: libera as telas que ainda não têm servidor. */
    val demo: Boolean

    /** Idade e guardião. `null` na demonstração. */
    val guardianship: Guardianship?
    val me: StateFlow<Profile>
    val chats: StateFlow<List<Chat>>

    /** Quem está digitando, por conversa, em um texto pronto para mostrar. */
    val typing: StateFlow<Map<String, String>>

    /** Da mais nova para a mais antiga. */
    val calls: StateFlow<List<Call>>

    /** Os meus primeiro, quando houver; depois, quem publicou por último. */
    val moments: StateFlow<List<MomentGroup>>

    /** [replyTo] é o id da mensagem citada. Com [preview], a mensagem leva a prévia do primeiro link do texto. */
    fun send(chatId: String, text: String, replyTo: String? = null, preview: Boolean = true)

    /** `null` na demonstração. */
    val linkPreviews: LinkPreviews?
    fun sendContact(chatId: String, contact: SharedContact, replyTo: String? = null)
    fun sendFile(chatId: String, draft: FileDraft, caption: String, replyTo: String? = null)

    /** Os stickers guardados neste aparelho. */
    val stickers: StickerBox
    fun sendGif(chatId: String, gif: RemoteGif, replyTo: String? = null)

    /** `null` se a busca não está ligada no servidor. */
    suspend fun gifSearch(): GifSearch?

    /** Baixa um arquivo que esperava a pessoa pedir. */
    fun download(chatId: String, messageId: String)

    // Localização

    /** Com [liveFor], em milissegundos, ela segue se atualizando. Só uma por conversa: a nova encerra a anterior. */
    fun sendLocation(chatId: String, place: Place, liveFor: Long? = null, replyTo: String? = null)

    /** Onde esta pessoa aparece em tempo real. Quem lê confere se [LiveShare.until] já passou. */
    val sharing: StateFlow<List<LiveShare>>

    /** Conta a posição nova a todas as conversas de [sharing]. Falha com [kotlinx.io.IOException] sem rede. */
    suspend fun updateLocation(place: Place)

    /** Sem [chatId], para em todas. */
    fun stopSharing(chatId: String? = null)

    /** Uma reação por pessoa em cada mensagem. `null` tira a minha. */
    fun react(chatId: String, messageId: String, emoji: String?)
    fun markRead(chatId: String)
    fun onTyping(chatId: String)

    /** Números para as duas pessoas compararem. `null` enquanto não há chaves de [userId], necessário só em grupos. */
    fun securityCode(chatId: String, userId: String? = null): String?

    /**
     * Busca as mensagens com o app fechado e devolve as conversas que receberam alguma.
     * Falha com [kotlinx.io.IOException] se não houver rede.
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

    /** `null` remove a foto. */
    fun setGroupPhoto(chatId: String, jpeg: ByteArray?)
    fun setMyPhoto(jpeg: ByteArray?)

    // Organizar. Tudo fica só neste aparelho e no backup.

    /** `false` se já há [MAX_PINNED] fixadas. */
    fun setPinned(chatId: String, pinned: Boolean): Boolean

    val lists: StateFlow<List<ChatList>>

    /** Cria a lista ou troca a que tem o mesmo id. */
    fun saveList(list: ChatList)
    fun deleteList(id: String)

    /** Só em conversas a dois. `null` desfaz. */
    fun linkPhoneContact(chatId: String, phone: PhoneContact?)

    // Avisos. Também não saem deste aparelho.

    fun setFavorite(chatId: String, favorite: Boolean)
    fun setAlerts(chatId: String, alerts: ChatAlerts)
    val alertSettings: StateFlow<AlertSettings>
    fun saveAlertSettings(settings: AlertSettings)

    // Segurança

    /** Só em conversas a dois. A outra pessoa não é avisada. */
    suspend fun setBlocked(chatId: String, blocked: Boolean)
    suspend fun report(report: ReportDraft)

    // Apagar

    /** Com [everyone], some também dos outros aparelhos; só vale para as próprias mensagens. */
    fun eraseMessage(chatId: String, messageId: String, everyone: Boolean)

    /** Apaga o histórico deste aparelho. Um grupo de que ainda se participa continua na lista. */
    fun clearChat(chatId: String)

    // Backup

    val backup: StateFlow<BackupStatus>

    /** Cria a cópia no servidor, no lugar da que houver, e passa a repetir todo dia. */
    suspend fun enableBackup(password: String)
    suspend fun backupNow()
    suspend fun changeBackupPassword(password: String)
    suspend fun disableBackup()

    /** Junta a cópia ao que já existe aqui e deixa o backup ligado. `false` se a senha está errada. */
    suspend fun restoreBackup(password: String): Boolean

    /** Não oferecer de novo. A cópia continua no servidor. */
    fun skipRestore()

    // Momentos

    /** Pessoas para quem já escrevi, e se cada uma vê os meus momentos. */
    val momentAudience: StateFlow<List<AudienceMember>>
    fun showMomentsTo(chatId: String, show: Boolean)
    fun postMoment(draft: FileDraft, caption: String)

    /** Apaga também do servidor e dos aparelhos de quem recebeu. */
    fun deleteMoment(id: String)
    fun markMomentSeen(id: String)

    /** Vai para a conversa com quem publicou. */
    fun replyToMoment(id: String, text: String)

    // Chamadas

    /** O que chega das outras pessoas. Cada passo sai uma vez, então só um lugar pode escutar. */
    val callSignals: Flow<CallSignal>
    fun sendCallSignal(chatId: String, step: CallStep, note: CallNote)
    val roomSignals: Flow<RoomSignal>
    fun sendRoomNote(chatId: String, note: RoomNote)
    suspend fun relay(): RelayDto

    /** Guarda a chamada na conversa. Repetir com o mesmo [id] só muda algo em grupos, onde dá para entrar depois ou voltar. */
    fun recordCall(chatId: String, id: String, outgoing: Boolean, record: CallRecord, startedAt: Long, serverId: Long)

    // Agendar

    /** Mensagens esperando a hora, por conversa, da mais próxima para a mais distante. */
    val scheduled: StateFlow<Map<String, List<ScheduledMessage>>>
    fun schedule(chatId: String, text: String, sendAt: Long, replyTo: String? = null)
    fun cancelScheduled(id: String)
    fun sendScheduledNow(id: String)

    /** Envia o que já venceu, mesmo com o app fechado. `false` se algo ainda não saiu. */
    suspend fun deliverScheduled(): Boolean
}
