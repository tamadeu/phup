package br.com.kobbo.phup.data

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface AccountState {
    data object SignedOut : AccountState
    data object MissingProfile : AccountState
    class Ready(val repository: ChatRepository) : AccountState
}

/** Entrada, perfil e saída. O token fica na área privada do app, que não entra em backup. */
class Accounts(
    context: Context,
    private val api: HttpApi,
    private val foreground: StateFlow<Boolean>,
    private val scope: CoroutineScope,
) {
    private val preferences = context.getSharedPreferences("conta", Context.MODE_PRIVATE)
    private val directory = context.filesDir
    private var token: String? = preferences.getString("token", null)
    private var accountScope: CoroutineScope? = null

    private val _state = MutableStateFlow(open())
    val state = _state.asStateFlow()

    suspend fun requestCode(email: String) = api.requestCode(email)

    suspend fun verify(email: String, code: String) {
        val login = api.verify(email, code, "${Build.MANUFACTURER} ${Build.MODEL}")
        token = login.token
        remember(login.user)
    }

    suspend fun updateProfile(name: String, username: String) {
        val token = token ?: return signOut()
        try {
            remember(api.withToken(token).updateProfile(name, username))
        } catch (e: ApiException) {
            if (e.status == 401) signOut()
            throw e
        }
    }

    fun logout() {
        val old = token ?: return
        signOut()
        scope.launch {
            try {
                api.withToken(old).logout()
            } catch (_: IOException) {
                // Sem rede: o token já foi apagado daqui e vence sozinho no servidor.
            }
        }
    }

    @Synchronized
    private fun signOut() {
        accountScope?.cancel()
        accountScope = null
        token = null
        preferences.edit(commit = true) { clear() }
        deleteChats(except = null)
        _state.value = AccountState.SignedOut
    }

    @Synchronized
    private fun remember(user: UserDto) {
        preferences.edit(commit = true) {
            putString("token", token)
            putString("user", ApiJson.encodeToString(user))
        }
        _state.value = open()
    }

    private fun open(): AccountState {
        val token = token ?: return AccountState.SignedOut
        val user = runCatching { ApiJson.decodeFromString<UserDto>(preferences.getString("user", "")!!) }.getOrNull()
            ?: return AccountState.SignedOut
        if (user.username == null) return AccountState.MissingProfile
        accountScope?.cancel()
        val file = File(directory, "$CHATS_PREFIX${user.id}.json")
        deleteChats(except = file)
        val own = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        accountScope = own
        return AccountState.Ready(
            RemoteChatRepository(api.withToken(token), user, file, foreground, own, ::signOut),
        )
    }

    /** Um arquivo por conta: uma gravação atrasada de quem saiu nunca aparece para quem entrou. */
    private fun deleteChats(except: File?) {
        directory.listFiles { file -> file.name.startsWith(CHATS_PREFIX) && file != except }?.forEach { it.delete() }
    }

    private companion object {
        const val CHATS_PREFIX = "conversas-"
    }
}
