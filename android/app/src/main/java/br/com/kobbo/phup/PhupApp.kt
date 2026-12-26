package br.com.kobbo.phup

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import br.com.kobbo.phup.data.AccountState
import br.com.kobbo.phup.data.Accounts
import br.com.kobbo.phup.data.AndroidAccountStorage
import br.com.kobbo.phup.data.FakeChatRepository
import br.com.kobbo.phup.data.HttpApi
import br.com.kobbo.phup.data.LinkPreviews
import br.com.kobbo.phup.data.OkHttpTransport
import br.com.kobbo.phup.data.WebLinkReader
import br.com.kobbo.phup.location.LocationHost
import br.com.kobbo.phup.media.toLinkPicture
import br.com.kobbo.phup.push.Notifier
import br.com.kobbo.phup.push.Schedule
import br.com.kobbo.phup.ui.Preferences
import br.com.kobbo.phup.ui.ThemeSettings
import br.com.kobbo.phup.call.CallCenter
import br.com.kobbo.phup.call.CallHost
import br.com.kobbo.phup.call.RtcEngine
import br.com.kobbo.phup.call.hasHeadset
import br.com.kobbo.phup.data.ChatRepository
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class PhupApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val visible = MutableStateFlow(false)
    val foreground = visible.asStateFlow()
    val inForeground get() = foreground.value

    /** Só a janelinha da chamada aparece, por cima de outro app: as conversas não estão à vista. */
    val onlyCallWindow get() = callFloating && !conversationsShown
    @Volatile var callFloating = false
    @Volatile var conversationsShown = false

    /** Com o app na tela ou em uma chamada, ele fica conectado ao servidor. */
    private val connected = MutableStateFlow(false)

    val pushToken = MutableStateFlow<String?>(null)

    private val http by lazy { OkHttpTransport.client() }

    /** Rede em uso, por onde a conexão com o servidor passa. */
    private val network by lazy {
        val manager = getSystemService(ConnectivityManager::class.java)
        val current = MutableStateFlow(manager.activeNetwork?.networkHandle ?: 0)
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (current.value == network.networkHandle) return
                http.connectionPool.evictAll() // as conexões guardadas são da rede antiga
                current.value = network.networkHandle
            }
        })
        current
    }

    val theme by lazy { ThemeSettings(Preferences(this, "aparencia")) }

    private val linkPreviews by lazy { LinkPreviews(WebLinkReader(File(cacheDir, "links"), ::toLinkPicture), Preferences(this, "links"), scope) }

    /** Usado quando o app é compilado sem endereço de servidor. */
    val demoRepository by lazy { FakeChatRepository(scope) }

    val accounts: Accounts? by lazy {
        BuildConfig.API_URL.takeIf { it.isNotEmpty() }?.let { url ->
            Accounts(AndroidAccountStorage(this), HttpApi(url, OkHttpTransport(http)), connected, pushToken, network, scope, linkPreviews)
        }
    }

    /** A conta em uso, se houver. */
    val repository: Flow<ChatRepository?> by lazy {
        accounts?.state?.map { (it as? AccountState.Ready)?.repository } ?: flowOf(null)
    }

    /** A mesma conta, para quem precisa da resposta na hora. */
    val currentRepository: ChatRepository? get() = (accounts?.state?.value as? AccountState.Ready)?.repository

    val rtc by lazy { RtcEngine(this) }
    val calls by lazy {
        CallCenter(CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)), repository, rtc::open, rtc::openRoom, headset = { hasHeadset(this) })
    }

    override fun onCreate() {
        super.onCreate()
        CallHost(this, calls).start(scope)
        LocationHost(this).start(scope)
        scope.launch { combine(visible, calls.state) { shown, call -> shown || call != null }.collect { connected.value = it } }
        Notifier.createChannel(this)
        startFirebase()
        keepAlarm()
        watchApprovals()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                visible.value = true
                requestPushToken()
            }

            override fun onStop(owner: LifecycleOwner) {
                visible.value = false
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

    /** Com o app aberto, o guardião já vê os pedidos: só os que vierem depois viram notificação. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun watchApprovals() {
        val state = repository.flatMapLatest { it?.guardianship?.state ?: flowOf(null) }
        scope.launch {
            combine(state, foreground) { current, shown -> current?.pending.takeIf { shown } }
                .collect { if (it != null) Notifier.seenApprovals(this@PhupApp, it) }
        }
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
