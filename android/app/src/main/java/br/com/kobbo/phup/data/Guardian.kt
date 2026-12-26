package br.com.kobbo.phup.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

// Idade e guardião. Sem nada do Android, para servir também ao iPhone.

@Serializable
data class GuardianStatusDto(
    /** A idade já foi confirmada com um documento. */
    val verified: Boolean = false,
    val adult: Boolean = false,
    /** Sem guardião, esta conta não conversa. */
    val required: Boolean = false,
    val guardian: UserDto? = null,
    /** O servidor consegue ler documentos agora. */
    val documents: Boolean = false,
)

@Serializable
data class GuardianCodeDto(val code: String, /** Até vencer. */ val seconds: Long)

/** Um adolescente de quem esta conta é guardiã. */
@Serializable
data class WardDto(val id: String, val username: String? = null, val name: String? = null, val pending: Int = 0)

/** Um contato ou grupo do adolescente. O nome do grupo é cifrado, e o servidor não o conhece. */
@Serializable
data class ApprovalDto(
    val id: String,
    val status: String,
    val group: Boolean,
    val people: List<UserDto>,
    val askedBy: String? = null,
) {
    val pending get() = status == "pending"
    val approved get() = status == "approved"
}

interface GuardianApi {
    suspend fun guardian(): GuardianStatusDto
    suspend fun sendDocument(front: ByteArray, back: ByteArray?)
    suspend fun guardianCode(): GuardianCodeDto
    suspend fun leaveGuardian()
    suspend fun wards(): List<WardDto>
    suspend fun addWard(code: String)
    suspend fun removeWard(id: String)
    suspend fun approvals(wardId: String): List<ApprovalDto>
    suspend fun decide(wardId: String, approvalId: String, approved: Boolean)
}

data class GuardianState(
    val status: GuardianStatusDto = GuardianStatusDto(),
    val wards: List<WardDto> = emptyList(),
    /** Muda a cada busca, para as telas abertas se atualizarem. */
    val version: Long = 0,
) {
    val pending get() = wards.sumOf { it.pending }

    /** Falta mostrar um documento, e o servidor consegue lê-lo. */
    val needsDocument get() = status.documents && !status.verified
    val needsGuardian get() = status.required && status.guardian == null

    /** Enquanto o servidor não oferece a leitura de documentos, nada disso aparece no app. */
    val available get() = status.documents || status.verified

    /** Uma linha para a lista de ajustes. */
    val summary
        get() = when {
            needsDocument -> "Confirmar idade"
            needsGuardian -> "Falta vincular"
            pending == 1 -> "1 pedido"
            pending > 1 -> "$pending pedidos"
            else -> status.guardian?.shownName.orEmpty()
        }
}

/** A idade desta conta, o guardião dela e de quem ela é guardiã. As falhas chegam a quem chamou. */
class Guardianship(private val api: GuardianApi) {
    private val refreshing = Mutex()
    private val _state = MutableStateFlow<GuardianState?>(null)

    /** `null` até a primeira resposta do servidor. */
    val state = _state.asStateFlow()

    suspend fun refresh(): GuardianState = refreshing.withLock {
        val status = try {
            api.guardian()
        } catch (e: ApiException) {
            if (e.status != 404) throw e
            GuardianStatusDto() // servidor de antes do guardião
        }
        val wards = if (status.adult) api.wards() else emptyList()
        GuardianState(status, wards, (_state.value?.version ?: 0) + 1).also { _state.value = it }
    }

    suspend fun sendDocument(front: ByteArray, back: ByteArray?) {
        try {
            api.sendDocument(front, back)
        } catch (e: ApiException) {
            // A resposta de um envio anterior se perdeu no caminho.
            if (e.code != "already_verified") throw e
        }
        refresh()
    }

    suspend fun newCode() = api.guardianCode()

    suspend fun leave() {
        api.leaveGuardian()
        refresh()
    }

    /** Quem chama já confirmou na tela que é responsável pelo adolescente. */
    suspend fun addWard(code: String) {
        api.addWard(code)
        refresh()
    }

    suspend fun removeWard(id: String) {
        api.removeWard(id)
        refresh()
    }

    suspend fun approvals(wardId: String) = api.approvals(wardId)

    suspend fun decide(wardId: String, approvalId: String, approved: Boolean) {
        api.decide(wardId, approvalId, approved)
        refresh()
    }
}

val UserDto.shownName get() = name ?: username?.let { "@$it" } ?: "Conta excluída"
val WardDto.shownName get() = name ?: username?.let { "@$it" } ?: "Adolescente"

/** Quem é o contato, ou quem está no grupo. */
fun ApprovalDto.title(): String {
    if (!group) return people.firstOrNull()?.shownName ?: "Conta excluída"
    val names = people.take(3).map { it.shownName.substringBefore(' ') }
    val others = people.size - names.size
    return when {
        names.isEmpty() -> "Grupo sem outras pessoas"
        others > 0 -> "Grupo com ${names.joinToString(", ")} e mais $others"
        names.size == 1 -> "Grupo com ${names.single()}"
        else -> "Grupo com ${names.dropLast(1).joinToString(", ")} e ${names.last()}"
    }
}

/** De onde veio o pedido. `null` se não há o que contar. */
fun ApprovalDto.origin(ward: WardDto): String? {
    val author = if (askedBy == ward.id) ward.shownName else people.find { it.id == askedBy }?.shownName
    return author?.let { "Pedido de $it" }
}

/** Em dois blocos, mais fácil de ditar e de copiar. */
fun String.asGuardianCode() = chunked(4).joinToString(" ")
