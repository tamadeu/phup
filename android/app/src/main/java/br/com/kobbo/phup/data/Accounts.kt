package br.com.kobbo.phup.data

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface AccountState {
    data class SignedOut(val notice: String? = null) : AccountState
    data object MissingProfile : AccountState
    class Ready(val repository: ChatRepository) : AccountState
}

/** Entrada, perfil e saída. O token fica na área privada do app, que não entra em backup. */
class Accounts(
    private val context: Context,
    private val api: HttpApi,
    private val foreground: StateFlow<Boolean>,
    private val pushToken: StateFlow<String?>,
    private val network: StateFlow<Long>,
    private val scope: CoroutineScope,
    private val linkPreviews: LinkPreviews,
) {
    private val preferences = context.getSharedPreferences("conta", Context.MODE_PRIVATE)
    private var token: String? = preferences.getString("token", null)
    private var deviceId: String? = preferences.getString("device_id", null)
    private var accountScope: CoroutineScope? = null

    private val _state = MutableStateFlow(open())
    val state = _state.asStateFlow()

    suspend fun requestCode(email: String) = api.requestCode(email)

    suspend fun verify(email: String, code: String) {
        val login = api.verify(email, code, "${Build.MANUFACTURER} ${Build.MODEL}")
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
            context.deleteDatabase(SqliteChatStore.fileName(user.id))
            scope.launch { mediaFolder(user).deleteRecursively() }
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

    @Synchronized
    private fun signOut(notice: String?) {
        accountScope?.cancel()
        accountScope = null
        token = null
        deviceId = null
        preferences.edit(commit = true) { clear() }
        _state.value = AccountState.SignedOut(notice)
    }

    @Synchronized
    private fun remember(user: UserDto) {
        preferences.edit(commit = true) {
            putString("token", token)
            putString("device_id", deviceId)
            putString("user", ApiJson.encodeToString(user))
        }
        _state.value = open()
    }

    private fun mediaFolder(user: UserDto) = File(context.filesDir, "media-${user.id}")

    private fun savedUser(): UserDto? =
        runCatching { ApiJson.decodeFromString<UserDto>(preferences.getString("user", "")!!) }.getOrNull()

    private fun open(): AccountState {
        val token = token ?: return AccountState.SignedOut()
        // Contas da versão sem criptografia não têm aparelho e precisam entrar de novo.
        val deviceId = deviceId ?: return AccountState.SignedOut()
        val user = savedUser() ?: return AccountState.SignedOut()
        if (user.username == null) return AccountState.MissingProfile
        accountScope?.cancel()
        val own = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        accountScope = own
        val store = SqliteChatStore(context, user.id)
        val account = api.withToken(token)
        return AccountState.Ready(
            RemoteChatRepository(
                account, user, deviceId, store, mediaFolder(user), foreground, pushToken, own, ::expire, network,
                guardianship = Guardianship(account), linkPreviews = linkPreviews,
            ),
        )
    }
}
