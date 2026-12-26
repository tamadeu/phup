package br.com.kobbo.phup.data

import br.com.kobbo.phup.res.Res
import br.com.kobbo.phup.res.avatar_bia
import br.com.kobbo.phup.res.avatar_caio
import br.com.kobbo.phup.res.avatar_eu
import br.com.kobbo.phup.res.avatar_ines
import br.com.kobbo.phup.res.avatar_mae
import br.com.kobbo.phup.res.avatar_predio
import br.com.kobbo.phup.res.avatar_rafa
import br.com.kobbo.phup.res.avatar_trilha
import br.com.kobbo.phup.res.scene_cafe
import br.com.kobbo.phup.res.scene_praia
import br.com.kobbo.phup.res.scene_serra
import br.com.kobbo.phup.res.scene_vinil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource

/** Dados fictícios em memória: tudo volta ao início quando o app é encerrado. */
class FakeChatRepository(private val scope: CoroutineScope) : ChatRepository {

    override val demo = true
    override val guardianship = null
    override val me = MutableStateFlow(Profile("Talles", null, Res.drawable.avatar_eu))

    private val nextId = MutableStateFlow(1L)
    private var replyCount = 0
    private val replies = listOf("Perfeito!", "Tô anotando aqui", "Combinado, te ligo mais tarde")

    private val bia = Contact("bia", "Bia Nogueira", Res.drawable.avatar_bia, username = "bia")
    private val caio = Contact("caio", "Caio Duarte", Res.drawable.avatar_caio, username = "caio")
    private val mae = Contact("mae", "Mãe", Res.drawable.avatar_mae, username = "mae")
    private val rafa = Contact("rafa", "Rafa Lima", Res.drawable.avatar_rafa, username = "rafa")
    private val ines = Contact("ines", "Inês Prado", Res.drawable.avatar_ines, username = "ines")
    private val trilha = Contact("trilha", "Trilha de domingo", Res.drawable.avatar_trilha, isGroup = true)
    private val predio = Contact("predio", "Vizinhos do 402", Res.drawable.avatar_predio, isGroup = true)
    private val vinil = Contact("vinil", "Clube do vinil", Res.drawable.scene_vinil, isGroup = true)
    private val cafe = Contact("cafe", "Turma do café", Res.drawable.scene_cafe, isGroup = true)
    private val serra = Contact("serra", "Casa na serra", Res.drawable.scene_serra, isGroup = true)

    private val _chats = MutableStateFlow(
        listOf(
            Chat(
                bia,
                listOf(
                    their("Sábado a gente foge pra praia?", "17:24"),
                    mine("Fecho agora. Que horas?", "17:26"),
                    message(audio(18), "17:28"),
                    message(Content.Photo("Olha esse lugar", 0.8f, MediaFile.Demo(Res.drawable.scene_praia)), "17:30"),
                    mine("Nossa, é aí mesmo que eu quero estar", "17:33", Reply("Bia", "Olha esse lugar")),
                    their("Então combinado", "17:37"),
                    their("Levo a canga e você leva o gelo", "17:38"),
                ),
                "17:38",
                unread = 2,
            ),
            Chat(
                trilha,
                listOf(
                    their("Alguém tem bastão sobrando?", "16:58", "Inês"),
                    mine("Tenho um par, levo", "17:05"),
                    their("Saímos às 6h da praça", "17:21", "Caio"),
                ),
                "17:21",
                unread = 1,
            ),
            Chat(mae, listOf(their("Vem almoçar no domingo?", "16:41"), mine("Chego pro almoço, sim!", "16:50")), "16:50", favorite = true),
            Chat(
                caio,
                listOf(
                    their("Conseguiu ver o orçamento?", "15:02"),
                    message(audio(42), "15:12", mine = true),
                ),
                "15:12",
            ),
            Chat(
                predio,
                listOf(their("Faltou água aí também?", "12:20", "Rafa"), their("A água já voltou", "13:04", "Inês")),
                "13:04",
                alerts = ChatAlerts(mutedUntil = FOREVER),
            ),
            Chat(rafa, listOf(their("Achei o disco que você queria", "19:40")), "Ontem", unread = 1),
            Chat(ines, listOf(their("O segredo é assar tampado", "18:02"), mine("Obrigado pela receita", "18:10")), "Ontem"),
            Chat(vinil, listOf(their("Sábado tem feira no centro", "11:15", "Rafa")), "Ontem"),
            Chat(cafe, listOf(their("Quem traz o pão de queijo?", "09:30", "Bia")), "Dom."),
            Chat(serra, listOf(mine("Fechado para o feriado", "20:12")), "Sáb."),
        ),
    )
    override val chats = _chats.asStateFlow()

    private val _typing = MutableStateFlow(emptyMap<String, String>())
    override val typing = _typing.asStateFlow()

    override val calls = MutableStateFlow(listOf(
        Call(mae, CallDirection.Incoming, "hoje, 16:12"),
        Call(caio, CallDirection.Missed, "hoje, 14:55"),
        Call(bia, CallDirection.Outgoing, "hoje, 11:30"),
        Call(bia, CallDirection.Incoming, "ontem, 20:04"),
        Call(rafa, CallDirection.Outgoing, "ontem, 18:47"),
        Call(ines, CallDirection.Incoming, "ontem, 10:21"),
        Call(mae, CallDirection.Missed, "ontem, 09:03"),
        Call(caio, CallDirection.Outgoing, "ontem, 08:40"),
    ))

    override val callSignals = emptyFlow<CallSignal>()

    override val roomSignals = emptyFlow<RoomSignal>()

    override fun sendRoomNote(chatId: String, note: RoomNote) = Unit

    override fun sendCallSignal(chatId: String, step: CallStep, note: CallNote) = Unit

    override suspend fun setBlocked(chatId: String, blocked: Boolean) {
        updateChat(chatId) { it.copy(contact = it.contact.copy(blocked = blocked)) }
    }

    override fun setPinned(chatId: String, pinned: Boolean) = false

    override val lists = MutableStateFlow(emptyList<ChatList>())

    override fun saveList(list: ChatList) = Unit

    override fun deleteList(id: String) = Unit

    override fun linkPhoneContact(chatId: String, phone: PhoneContact?) = Unit

    override fun setFavorite(chatId: String, favorite: Boolean) = updateChat(chatId) { it.copy(favorite = favorite) }

    override fun setAlerts(chatId: String, alerts: ChatAlerts) = updateChat(chatId) { it.copy(alerts = alerts) }

    override val alertSettings = MutableStateFlow(AlertSettings())

    override fun saveAlertSettings(settings: AlertSettings) {
        alertSettings.value = settings
    }

    override suspend fun report(report: ReportDraft) = Unit

    override suspend fun relay(): RelayDto = error("indisponível na demonstração")

    override fun recordCall(chatId: String, id: String, outgoing: Boolean, record: CallRecord, startedAt: Long, serverId: Long) = Unit

    override val moments = MutableStateFlow(
        listOf(
            demoMoment(bia, Res.drawable.scene_praia, 12),
            demoMoment(ines, Res.drawable.scene_cafe, 40),
            demoMoment(rafa, Res.drawable.scene_vinil, 180),
            demoMoment(caio, Res.drawable.scene_serra, 300),
        ),
    )

    private fun demoMoment(contact: Contact, image: DrawableResource, minutes: Long) = MomentGroup(
        contact,
        listOf(Moment(contact.id, MediaFile.Demo(image), "", nowMillis() - minutes * 60_000)),
    )

    override val momentAudience = MutableStateFlow(emptyList<AudienceMember>())

    override fun showMomentsTo(chatId: String, show: Boolean) = Unit

    override fun postMoment(draft: FileDraft, caption: String) = error("indisponível na demonstração")

    override fun deleteMoment(id: String) = error("indisponível na demonstração")

    override fun markMomentSeen(id: String) = moments.update { all ->
        all.map { group -> group.copy(moments = group.moments.map { if (it.id == id) it.copy(seen = true) else it }) }
    }

    override fun react(chatId: String, messageId: String, emoji: String?) = Unit

    override fun replyToMoment(id: String, text: String) = Unit

    override val scheduled = MutableStateFlow(emptyMap<String, List<ScheduledMessage>>())

    override fun schedule(chatId: String, text: String, sendAt: Long, replyTo: String?) = error("indisponível na demonstração")

    override fun cancelScheduled(id: String) = Unit

    override fun sendScheduledNow(id: String) = Unit

    override suspend fun deliverScheduled() = true

    override val linkPreviews = null

    override fun sendContact(chatId: String, contact: SharedContact, replyTo: String?) = error("indisponível na demonstração")

    override fun send(chatId: String, text: String, replyTo: String?, preview: Boolean) {
        val body = text.trim()
        val chat = chats.value.find { it.contact.id == chatId } ?: return
        if (body.isEmpty()) return

        val sent = message(Content.Text(body), now(), mine = true, delivery = Delivery.Delivered)
        append(chatId, sent)
        scope.launch {
            delay(600)
            setDelivery(chatId, sent.id, Delivery.Read)
            _typing.update { it + (chatId to "digitando") }
            delay(1_600)
            _typing.update { it - chatId }
            val reply = replies[replyCount++ % replies.size]
            append(chatId, their(reply, now(), author = if (chat.contact.isGroup) "Caio" else null))
        }
    }

    override fun sendFile(chatId: String, draft: FileDraft, caption: String, replyTo: String?) = error("indisponível na demonstração")

    override val stickers = NoStickers

    override fun sendGif(chatId: String, gif: RemoteGif, replyTo: String?) = error("indisponível na demonstração")

    override suspend fun gifSearch(): GifSearch? = null

    override fun download(chatId: String, messageId: String) = Unit

    override val sharing = MutableStateFlow(emptyList<LiveShare>())

    override fun sendLocation(chatId: String, place: Place, liveFor: Long?, replyTo: String?) = error("indisponível na demonstração")

    override suspend fun updateLocation(place: Place) = Unit

    override fun stopSharing(chatId: String?) = Unit

    override fun onTyping(chatId: String) = Unit

    override suspend fun fetch() = emptyList<Chat>()

    override fun securityCode(chatId: String, userId: String?): String? = null

    override fun openSelfChat(): String = error("indisponível na demonstração")

    override suspend fun startChat(username: String): String = error("indisponível na demonstração")

    override suspend fun createGroup(title: String, usernames: List<String>): String = error("indisponível na demonstração")

    override suspend fun addMembers(chatId: String, usernames: List<String>) = error("indisponível na demonstração")

    override suspend fun removeMember(chatId: String, userId: String) = error("indisponível na demonstração")

    override suspend fun makeAdmin(chatId: String, userId: String) = error("indisponível na demonstração")

    override suspend fun leaveGroup(chatId: String) = error("indisponível na demonstração")

    override fun setGroupPhoto(chatId: String, jpeg: ByteArray?) = error("indisponível na demonstração")

    override fun setMyPhoto(jpeg: ByteArray?) = error("indisponível na demonstração")

    override fun eraseMessage(chatId: String, messageId: String, everyone: Boolean) = error("indisponível na demonstração")

    override fun clearChat(chatId: String) = error("indisponível na demonstração")

    override val backup = MutableStateFlow(BackupStatus())

    override suspend fun enableBackup(password: String) = error("indisponível na demonstração")

    override suspend fun backupNow() = error("indisponível na demonstração")

    override suspend fun changeBackupPassword(password: String) = error("indisponível na demonstração")

    override suspend fun disableBackup() = error("indisponível na demonstração")

    override suspend fun restoreBackup(password: String): Boolean = error("indisponível na demonstração")

    override fun skipRestore() = Unit

    override fun renameGroup(chatId: String, title: String) = error("indisponível na demonstração")

    override fun markRead(chatId: String) = updateChat(chatId) { it.copy(unread = 0) }

    private fun append(chatId: String, message: Message) = _chats.update { all ->
        val chat = all.first { it.contact.id == chatId }
        val unread = if (message.mine) 0 else chat.unread + 1
        val updated = chat.copy(messages = chat.messages + message, listTime = message.time, unread = unread)
        listOf(updated) + all.filterNot { it.contact.id == chatId }
    }

    private fun setDelivery(chatId: String, messageId: String, delivery: Delivery) = updateChat(chatId) { chat ->
        chat.copy(messages = chat.messages.map { if (it.id == messageId) it.copy(delivery = delivery) else it })
    }

    private fun updateChat(chatId: String, change: (Chat) -> Chat) =
        _chats.update { all -> all.map { if (it.contact.id == chatId) change(it) else it } }

    private fun audio(seconds: Long) = Content.Audio(
        seconds * 1_000,
        listOf(28, 50, 78, 42, 64, 92, 57, 35, 71, 100, 64, 42, 57, 78, 50, 28, 64, 42, 71, 35, 21, 50, 64, 30),
        MediaFile.Demo(),
    )

    private fun their(text: String, time: String, author: String? = null) =
        message(Content.Text(text), time, author = author)

    private fun mine(text: String, time: String, replyTo: Reply? = null) =
        message(Content.Text(text), time, mine = true, replyTo = replyTo)

    private fun message(
        content: Content,
        time: String,
        mine: Boolean = false,
        delivery: Delivery = Delivery.Read,
        author: String? = null,
        replyTo: Reply? = null,
    ) = Message(nextId.getAndUpdate { it + 1 }.toString(), content, time, mine, delivery, author, replyTo)

    private fun now(): String = clockTime(nowMillis())
}
