package br.com.kobbo.phup.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

enum class Kind { Text, Notice, Unreadable, Photo, Audio }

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
) {
    val fromPerson get() = kind == Kind.Text || file != null
    val pending get() = mine && fromPerson && serverId == null && !failed
    val missingFile get() = !mine && file != null && !file.ready && !file.gone

    fun with(
        serverId: Long? = this.serverId,
        failed: Boolean = this.failed,
        payload: ByteArray? = this.payload,
        generation: Int = this.generation,
        file: StoredFile? = this.file,
    ) = StoredMessage(key, kind, mine, text, sentAt, serverId, failed, payload, generation, file)
}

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
)

/** Um grupo que criei e que o servidor ainda não confirmou. */
@Serializable
data class Candidate(
    val generation: Int,
    val clientId: String,
    val groupId: String,
    val peerKey: String,
    val welcome: Base64Bytes,
)

@Serializable
data class StoredChat(
    val id: String,
    val peer: UserDto,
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
    val peerKey: String? = null,
    val groupSince: Long = 0,
    val sentInGroup: Int = 0,
    val needsGroup: Boolean = true,
    /** Algo não abriu: é preciso um grupo novo mesmo sem nada para enviar. */
    val broken: Boolean = false,
) {
    /** Nunca vai ao servidor: as mensagens já nascem entregues, na posição zero da fila. */
    val isSelf get() = id == SELF

    val generation get() = groups.keys.maxOrNull() ?: 0
    val unread get() = messages.count { !it.mine && it.kind != Kind.Notice && (it.serverId ?: 0) > readId }
    val lastActivity get() = messages.lastOrNull()?.sentAt ?: openedAt

    fun change(key: String, mine: Boolean = true, transform: (StoredMessage) -> StoredMessage) =
        copy(messages = messages.map { if (it.mine == mine && it.key == key) transform(it) else it })

    /** O aparelho de destino mudou, e o que ele não recebeu se perdeu: volta tudo para a fila. */
    fun requeueUndelivered() = copy(
        messages = messages.map {
            val lost = it.mine && it.fromPerson && (it.serverId ?: 0) > peerDeliveredId
            if (lost) it.with(serverId = null, payload = null) else it
        },
    )

    companion object {
        /** Os ids do servidor são UUIDs, então este não se confunde com nenhum. */
        const val SELF = "eu"
    }
}
