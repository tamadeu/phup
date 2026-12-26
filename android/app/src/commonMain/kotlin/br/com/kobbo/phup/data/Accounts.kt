package br.com.kobbo.phup.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.IOException

sealed interface AccountState {
    data class SignedOut(val notice: String? = null) : AccountState
    data object MissingProfile : AccountState
    class Ready(val repository: ChatRepository) : AccountState
}

/** O que cada celular guarda de uma conta, sempre na área privada do app e fora do backup do aparelho. */
interface AccountStorage {
    /** Como este aparelho aparece para a pessoa. */
    val deviceName: String

    /** Token, aparelho e perfil. */
    fun read(): Map<String, String>

    /** Troca tudo de uma vez e só volta com o disco gravado. */
    fun write(values: Map<String, String>)

    fun openStore(userId: String): ChatStore
    fun deleteStore(userId: String)
    fun mediaFolder(userId: String): LocalFile
}

/** Entrada, perfil e saída. O token fica na área privada do app, que não entra em backup. */
class Accounts(
    private val storage: AccountStorage,
    private val api: HttpApi,
    private val foreground: StateFlow<Boolean>,
    private val pushToken: StateFlow<String?>,
    private val network: StateFlow<Long>,
    private val scope: CoroutineScope,
    /** `null` onde o app ainda não sabe abrir páginas para fazer a prévia. */
    private val linkPreviews: LinkPreviews?,
) {
    private val turn = Turn()
    private var token: String? = storage.read()["token"]
    private var deviceId: String? = storage.read()["device_id"]
    private var accountScope: CoroutineScope? = null

    private val _state = MutableStateFlow(open())
    val state = _state.asStateFlow()

    suspend fun requestCode(email: String) = api.requestCode(email)

    suspend fun verify(email: String, code: String) {
        val login = api.verify(email, code, storage.deviceName)
        token = login.token
        deviceId = login.deviceId
        remember(login.user)
    }

    /** Para confirmar a idade antes de a conta ter um perfil. */
    fun guardianship(): Guardianship? = token?.let { Guardianship(api.withToken(it)) }

    suspend fun updateProfile(name: String, username: String) {
        val token = token ?: return
        try {
            remember(api.withToken(token).updateProfile(name, username))
        } catch (e: ApiException) {
            if (e.status == 401) expire()
            throw e
        }
    }

    /** Apaga a conta no servidor e, só se der certo, tudo o que há dela neste aparelho. */
    suspend fun deleteAccount() {
        val token = token ?: return
        // Sair da tela no meio não pode deixar a conta excluída com as conversas ainda aqui.
        withContext(NonCancellable) {
            api.withToken(token).deleteAccount()
            forget("Sua conta foi excluída.")
        }
    }

    /** Sai e apaga as conversas, que só existem neste aparelho. */
    private fun forget(notice: String?) {
        val user = savedUser()
        signOut(notice)
        if (user != null) {
            storage.deleteStore(user.id)
            scope.launch(diskDispatcher) { storage.mediaFolder(user.id).deleteAll() }
        }
    }

    /** Sai de propósito. */
    fun logout() {
        val old = token ?: return
        forget(notice = null)
        scope.launch {
            try {
                api.withToken(old).logout()
            } catch (_: IOException) {
                // Sem rede: o token já foi apagado daqui e vence sozinho no servidor.
            }
        }
    }

    /** A sessão acabou no servidor. As conversas ficam guardadas para quando a pessoa voltar. */
    private fun expire() = signOut("Sua conta foi aberta em outro aparelho. Entre de novo para usar neste.")

    private fun signOut(notice: String?) = turn.hold {
        accountScope?.cancel()
        accountScope = null
        token = null
        deviceId = null
        storage.write(emptyMap())
        _state.value = AccountState.SignedOut(notice)
    }

    private fun remember(user: UserDto) = turn.hold {
        val values = mapOf("token" to token, "device_id" to deviceId, "user" to ApiJson.encodeToString(user))
        storage.write(buildMap { values.forEach { (key, value) -> if (value != null) put(key, value) } })
        _state.value = open()
    }

    private fun savedUser(): UserDto? =
        runCatching { ApiJson.decodeFromString<UserDto>(storage.read().getValue("user")) }.getOrNull()

    private fun open(): AccountState {
        val token = token ?: return AccountState.SignedOut()
        // Contas da versão sem criptografia não têm aparelho e precisam entrar de novo.
        val deviceId = deviceId ?: return AccountState.SignedOut()
        val user = savedUser() ?: return AccountState.SignedOut()
        if (user.username == null) return AccountState.MissingProfile
        accountScope?.cancel()
        val own = CoroutineScope(SupervisorJob() + diskDispatcher.limitedParallelism(1))
        accountScope = own
        val store = storage.openStore(user.id)
        val account = api.withToken(token)
        return AccountState.Ready(
            RemoteChatRepository(
                account, user, deviceId, store, storage.mediaFolder(user.id), foreground, pushToken, own, ::expire, network,
                guardianship = Guardianship(account), linkPreviews = linkPreviews,
            ),
        )
    }
}
