package br.com.kobbo.phup.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

enum class Kind {
    Text, Notice, Unreadable, Photo, Audio, File, Sticker,

    /** Com arquivo, veio da galeria ou do teclado. Sem ele, o texto é um [RemoteGif]. */
    Gif,

    /** O texto é um [StoredPlace]. */
    Location,

    /** O texto é um [SharedContact]. */
    Contact,

    // Viajam cifradas como as outras, mas contam algo sobre o grupo ou a pessoa.
    GroupCreated, GroupRenamed, GroupPhoto,

    /** Conta o nome e a foto do grupo a quem acabou de entrar. */
    GroupTitle,

    /** Leva a foto de perfil de quem envia. */
    Profile,

    // O texto destas três é o id do momento.
    Moment, MomentSeen, MomentErased,

    /** O emoji está no texto e a mensagem, em `reply`. Sem emoji, a reação foi tirada. */
    Reaction,

    // Combinam uma chamada. O texto é um [CallNote], apagado depois do envio.
    CallOffer, CallAnswer, CallEnd,

    // O mesmo em grupos, com um [RoomNote]. Só o convite acorda os aparelhos.
    CallInvite, CallTalk,

    /** Pede para apagar a mensagem cujo id está no texto. */
    EraseRequest,

    /** Quem enviou apagou para todos. */
    Erased,

    /** Apagada só neste aparelho. O lugar fica, para ela não voltar em um reenvio. */
    Hidden,

    /** Registro de uma chamada, que cada aparelho faz por conta própria. O texto é um [CallRecord]. */
    Call;

    /** Viaja em `attachment`, que as versões até a 1.0 não conhecem. */
    val isAttachment get() = this == File || this == Sticker || this == Gif

    val isEvent get() = this in GroupCreated..EraseRequest

    /** Trata dos Momentos e só vale em conversas a dois. */
    val isMoment get() = this in Moment..MomentErased

    /** Combina uma chamada, a dois ou em grupo. */
    val isCallNote get() = this in CallOffer..CallTalk

    /** Só vale em grupos. */
    val isRoomNote get() = this == CallInvite || this == CallTalk

    fun allowedIn(group: Boolean) = if (group) !isMoment && (!isCallNote || isRoomNote)
        else this == Profile || this == EraseRequest || this == Reaction || isMoment || (isCallNote && !isRoomNote)

    /** Não aparece na conversa. */
    val isSilent get() = this == GroupTitle || this == Profile || this == EraseRequest ||
        this == Hidden || this == Reaction || isMoment || isCallNote
}

class StoredMessage(
    /** O mesmo id nos dois aparelhos; é ele que evita mensagem repetida. */
    val key: String,
    val kind: Kind,
    val mine: Boolean,
    val text: String,
    val sentAt: Long,
    /** Lugar na fila do servidor. Uma mensagem minha sem ele ainda não saiu. */
    val serverId: Long? = null,
    val failed: Boolean = false,
    /** Já cifrada, para um reenvio repetir exatamente os mesmos bytes. */
    val payload: ByteArray? = null,
    val generation: Int = 0,
    val file: StoredFile? = null,
    /** Id de quem escreveu, só em grupos e só nas mensagens dos outros. */
    val author: String? = null,
    val reply: StoredReply? = null,
    /** Emoji de cada pessoa, pelo id dela. */
    val reactions: Map<String, String> = emptyMap(),
    /** A prévia de um link do texto. */
    val link: StoredLink? = null,
) {
    /** Uma mensagem comum, que dá para citar, reagir e apagar. */
    val isPlain get() = kind == Kind.Text || kind == Kind.Location || kind == Kind.Contact || kind == Kind.Gif || file != null

    val fromPerson get() = isPlain || kind.isEvent

    /** Merece contador de não lidas e notificação. */
    val isNews get() = !mine && (isPlain || kind == Kind.Unreadable || callRecord?.outcome == CallOutcome.Missed)

    val place get() = if (kind == Kind.Location) runCatching { ApiJson.decodeFromString<StoredPlace>(text) }.getOrNull() else null

    val contact get() = if (kind == Kind.Contact) runCatching { ApiJson.decodeFromString<SharedContact>(text) }.getOrNull() else null

    val gif get() = if (kind == Kind.Gif && file == null) runCatching { ApiJson.decodeFromString<RemoteGif>(text) }.getOrNull() else null

    val callRecord get() = if (kind == Kind.Call) runCatching { ApiJson.decodeFromString<CallRecord>(text) }.getOrNull() else null
    val pending get() = mine && fromPerson && serverId == null && !failed

    /** O mesmo lugar na conversa, sem o conteúdo. */
    fun erased(kind: Kind) = StoredMessage(key, kind, mine, "", sentAt, serverId, generation = generation, author = author)

    val missingFile get() = !mine && file != null && !file.ready && !file.gone && file.wanted

    fun with(
        serverId: Long? = this.serverId,
        failed: Boolean = this.failed,
        payload: ByteArray? = this.payload,
        generation: Int = this.generation,
        file: StoredFile? = this.file,
        reactions: Map<String, String> = this.reactions,
        text: String = this.text,
        link: StoredLink? = this.link,
    ) = StoredMessage(key, kind, mine, text, sentAt, serverId, failed, payload, generation, file, author, reply, reactions, link)
}

/** O que foi citado. O texto vai junto porque quem recebe pode não ter mais a mensagem. */
@Serializable
data class StoredReply(
    val id: String,
    /** Id de quem escreveu o que foi citado. */
    val author: String = "",
    val text: String = "",
    /** A citação é de um Momento. */
    val moment: Boolean = false,
)

/** O que vai na mensagem cifrada para combinar uma chamada. */
@Serializable
data class CallNote(
    val id: String,
    /** Descrição da conexão, com a impressão digital das chaves do som e da imagem. */
    val sdp: String = "",
    /** Por que acabou. */
    val reason: String = "",
    /** Quem liga pede uma chamada de vídeo. */
    val video: Boolean = false,
)

enum class RoomStep {
    /** Começou uma chamada. É o único passo que faz tocar. */
    Ring,
    Join,

    /** Está na chamada: em resposta a [Join], ou a todos, de tempos em tempos. */
    Here,
    Offer, Answer, Leave,
}

/** O que vai na mensagem cifrada para combinar uma chamada em grupo. Todo o grupo recebe. */
@Serializable
data class RoomNote(
    val id: String,
    /** Um [RoomStep]. Em texto, para um passo de uma versão mais nova não estragar a mensagem. */
    val step: String,
    /** A quem se dirige. Vazio vale para todos. */
    val to: String = "",
    /** Qual das conexões entre as duas pessoas. */
    val link: String = "",
    val sdp: String = "",
    val video: Boolean = false,
    /** Quem está na chamada com quem envia. */
    val people: List<String> = emptyList(),
) {
    val action get() = RoomStep.entries.find { it.name == step }
}

@Serializable
data class CallRecord(val outcome: CallOutcome, val durationMs: Long = 0, val video: Boolean = false)

/** O que o banco guarda junto em uma coluna só. */
@Serializable
class MessageExtras(val reply: StoredReply? = null, val reactions: Map<String, String> = emptyMap(), val link: StoredLink? = null)

@Serializable
data class StoredScheduled(val id: String, val chatId: String, val text: String, val sendAt: Long, val reply: StoredReply? = null)

@Serializable
data class StoredFile(
    val id: String,
    val key: String,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val waveform: List<Int> = emptyList(),
    val uploaded: Boolean = false,
    /** O conteúdo aberto está neste aparelho. */
    val ready: Boolean = false,
    val gone: Boolean = false,
    // Só em arquivos que não são foto nem áudio.
    val name: String = "",
    val size: Long = 0,
    val parts: Int = 1,
    /** Partes que já subiram ou desceram. */
    val done: Int = 0,
    /** Bytes que já desceram. */
    val received: Long = 0,
    /** Se for para baixar sem esperar a pessoa pedir. */
    val wanted: Boolean = true,
)

/** Foto de uma pessoa ou de um grupo. Sem [file], ela foi removida. */
@Serializable
data class StoredPhoto(val file: String, val at: Long)

@Serializable
data class StoredMoment(
    val id: String,
    /** Id da pessoa que publicou. */
    val author: String,
    val key: String,
    val caption: String,
    val width: Int,
    val height: Int,
    val createdAt: Long,
    /** A foto aberta está neste aparelho. */
    val ready: Boolean = false,
    val seen: Boolean = false,
    // Só nos meus.
    val uploaded: Boolean = false,
    val failed: Boolean = false,
    /** Conversas que recebem. */
    val audience: List<String> = emptyList(),
    /** Ids de quem viu. */
    val viewers: List<String> = emptyList(),
)

@Serializable
data class StoredMoments(
    val all: List<StoredMoment> = emptyList(),
    /** Conversas que não recebem os meus momentos. */
    val hiddenFrom: Set<String> = emptySet(),
)

/** Um grupo que criei e que o servidor ainda não confirmou. */
@Serializable
data class Candidate(
    val generation: Int,
    val clientId: String,
    val groupId: String,
    /** Chave de identidade do aparelho de cada pessoa. */
    val keys: Map<String, String> = emptyMap(),
    val welcome: Base64Bytes,
)

/** Outra pessoa de um grupo. Quem saiu continua na lista, para as mensagens dela terem nome. */
@Serializable
data class StoredMember(
    val id: String,
    val username: String? = null,
    val name: String? = null,
    val admin: Boolean = false,
    val active: Boolean = true,
) {
    val label get() = name ?: username ?: "Alguém"
}

@Serializable
data class StoredChat(
    val id: String,
    /** A outra pessoa de uma conversa a dois. */
    val peer: UserDto? = null,
    val openedAt: Long,
    @Transient val messages: List<StoredMessage> = emptyList(),
    /** Tudo o que a outra pessoa mandou até aqui já está guardado. */
    val syncedId: Long = 0,
    val readId: Long = 0,
    // O que o servidor já sabe dos dois valores acima.
    val ackedId: Long = 0,
    val ackedReadId: Long = 0,
    val peerDeliveredId: Long = 0,
    val peerReadId: Long = 0,
    /** Os dois últimos grupos, por geração: mensagens do anterior ainda podem estar na fila. */
    val groups: Map<Int, String> = emptyMap(),
    val candidate: Candidate? = null,
    /** Usado até a versão 0.7, quando toda conversa era a dois. */
    val peerKey: String? = null,
    val peerKeys: Map<String, String> = emptyMap(),
    val groupSince: Long = 0,
    val sentInGroup: Int = 0,
    val needsGroup: Boolean = true,
    /** Algo não abriu: é preciso um grupo novo mesmo sem nada para enviar. */
    val broken: Boolean = false,
    /** Nunca muda: o servidor não consegue transformar uma conversa a dois em grupo. */
    val group: Boolean = false,
    val members: List<StoredMember> = emptyList(),
    /** Esta conta administra o grupo. */
    val admin: Boolean = false,
    /** Esta conta não faz mais parte do grupo. */
    val left: Boolean = false,
    val title: String = "",
    val titleAt: Long = 0,
    /** Apagada da lista até alguém escrever de novo. */
    val hidden: Boolean = false,
    /** Já escrevi para esta pessoa: ela pode ver minha foto e meus momentos. */
    val wrote: Boolean = false,
    /** Que versão da minha foto cada pessoa já recebeu nesta conversa. */
    val photoSent: Map<String, String> = emptyMap(),
    /** A foto atual do grupo foi posta por esta conta, que a manda a quem ainda não tem. */
    val groupPhotoMine: Boolean = false,
    val groupPhotoSent: Map<String, String> = emptyMap(),
    /** Eu bloqueei a outra pessoa. */
    val blocked: Boolean = false,
    /** Quando foi fixada no topo. Zero se não está. */
    val pinnedAt: Long = 0,
    /** Só em conversas a dois. */
    val phone: PhoneContact? = null,
    val favorite: Boolean = false,
    val alerts: ChatAlerts = ChatAlerts(),
) {
    /** Nunca vai ao servidor: as mensagens já nascem entregues, na posição zero da fila. */
    val isSelf get() = id == SELF

    val generation get() = groups.keys.maxOrNull() ?: 0
    /** A outra pessoa excluiu a conta: o servidor só manda de volta quem não tem mais usuário. */
    val gone get() = !group && !isSelf && peer != null && peer.username == null

    val unread get() = messages.count(::isUnread)
    val firstUnread get() = messages.firstOrNull(::isUnread)?.key
    val lastActivity get() = messages.lastOrNull { !it.kind.isSilent }?.sentAt ?: openedAt

    private fun isUnread(message: StoredMessage) = message.isNews && (message.serverId ?: 0) > readId

    val hasMyWords get() = wrote || messages.any { it.mine && it.serverId != null && !it.kind.isSilent }

    /** Ids das outras pessoas que participam agora. */
    val people get() = if (group) members.filter { it.active }.map { it.id } else listOfNotNull(peer?.id)

    fun keyOf(userId: String) = peerKeys[userId] ?: peerKey.takeIf { userId == peer?.id }

    fun nameOf(userId: String) = members.find { it.id == userId }?.label ?: peer?.name ?: "Alguém"

    fun change(key: String, mine: Boolean = true, transform: (StoredMessage) -> StoredMessage) =
        copy(messages = messages.map { if (it.mine == mine && it.key == key) transform(it) else it })

    /** O aparelho de destino mudou, e o que ele não recebeu se perdeu: volta tudo para a fila. */
    fun requeueUndelivered() = copy(
        messages = messages.map {
            val lost = it.mine && it.fromPerson && (it.serverId ?: 0) > peerDeliveredId
            if (lost) it.with(serverId = null, payload = null) else it
        },
    )

    /** O mesmo em um grupo, mas só para o que se perdeu, e nunca para quem entrou depois. */
    fun requeueLost(remote: List<MemberDto>): StoredChat {
        val newest = remote.maxOfOrNull { it.joinedId } ?: return this
        fun lost(id: Long) = id > newest && remote.any { id > it.deliveredId && id <= it.skippedId }
        if (messages.none { it.mine && it.fromPerson && lost(it.serverId ?: 0) }) return this
        return copy(messages = messages.map { if (it.mine && it.fromPerson && lost(it.serverId ?: 0)) it.with(serverId = null, payload = null) else it })
    }

    companion object {
        /** Os ids do servidor são UUIDs, então este não se confunde com nenhum. */
        const val SELF = "eu"
    }
}
