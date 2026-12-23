package br.com.kobbo.phup

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import br.com.kobbo.phup.data.AccountState
import br.com.kobbo.phup.data.Accounts
import br.com.kobbo.phup.data.FakeChatRepository
import br.com.kobbo.phup.data.HttpApi
import br.com.kobbo.phup.push.Notifier
import br.com.kobbo.phup.push.Schedule
import br.com.kobbo.phup.ui.ThemeSettings
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class PhupApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val foreground = MutableStateFlow(false)
    val inForeground get() = foreground.value

    val pushToken = MutableStateFlow<String?>(null)

    val theme by lazy { ThemeSettings(this) }

    /** Usado quando o app é compilado sem endereço de servidor. */
    val demoRepository by lazy { FakeChatRepository(scope) }

    val accounts: Accounts? by lazy {
        BuildConfig.API_URL.takeIf { it.isNotEmpty() }?.let { url ->
            Accounts(this, HttpApi(url, HttpApi.client()), foreground, pushToken, scope)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannel(this)
        startFirebase()
        keepAlarm()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                foreground.value = true
                requestPushToken()
            }

            override fun onStop(owner: LifecycleOwner) {
                foreground.value = false
            }
        })
    }

    /** O alarme acompanha a próxima mensagem agendada. Voltar ao app confere de novo a permissão de alarmes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun keepAlarm() {
        val state = accounts?.state ?: return
        val next = state.flatMapLatest { account ->
            (account as? AccountState.Ready)?.repository?.scheduled
                ?.map { all -> all.values.flatten().minOfOrNull { it.sendAt } }
                ?: flowOf(null)
        }
        scope.launch { combine(next, foreground) { at, _ -> at }.collect { Schedule.set(this@PhupApp, it) } }
    }

    private fun startFirebase() {
        if (BuildConfig.FIREBASE_APP.isEmpty()) return
        val options = FirebaseOptions.Builder()
            .setProjectId(BuildConfig.FIREBASE_PROJECT)
            .setGcmSenderId(BuildConfig.FIREBASE_SENDER)
            .setApplicationId(BuildConfig.FIREBASE_APP)
            .setApiKey(BuildConfig.FIREBASE_KEY)
            .build()
        FirebaseApp.initializeApp(this, options)
    }

    /** Sem os serviços do Google no aparelho, o token nunca vem e o app segue sem notificações. */
    private fun requestPushToken() {
        if (BuildConfig.FIREBASE_APP.isEmpty() || pushToken.value != null) return
        FirebaseMessaging.getInstance().token.addOnSuccessListener { pushToken.value = it }
    }
}
