package br.com.kobbo.phup.call

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import br.com.kobbo.phup.PhupApp
import br.com.kobbo.phup.ui.CallScreen
import br.com.kobbo.phup.ui.PhupTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Fica fora da tela principal porque aparece por cima do bloqueio, e as conversas não podem ir junto. */
class CallActivity : ComponentActivity() {
    private val center get() = (application as PhupApp).calls

    /** O que fazer depois da pergunta das permissões. */
    private var waiting: (() -> Unit)? = null
    private var floating by mutableStateOf(false)

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val action = waiting
        waiting = null
        action?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        if (savedInstanceState == null) handle(intent)
        // Com vídeo, sair da tela deixa a chamada em uma janelinha.
        val leave = onBackPressedDispatcher.addCallback(this, enabled = false) { if (!shrink()) finish() }
        lifecycleScope.launch {
            center.state.map { it?.canFloat == true }.distinctUntilChanged().collect { video ->
                leave.isEnabled = video && canShrink
                if (canShrink) setPictureInPictureParams(window(video))
            }
        }
        lifecycleScope.launch {
            center.state.map { it?.cameraFailed == true }.distinctUntilChanged().collect { failed ->
                if (failed) warn("Não foi possível usar a câmera. Veja se outro app está com ela.")
            }
        }
        lifecycleScope.launch {
            center.state.collectLatest { call ->
                if (call != null) return@collectLatest
                while (waiting != null) delay(500) // a pergunta das permissões está aberta
                delay(1_000) // a chamada pedida agora ainda vai começar
                finish()
            }
        }
        setContent {
            PhupTheme((application as PhupApp).theme) {
                CallScreen(center, (application as PhupApp).rtc, floating, onAnswer = ::answer, onCamera = ::camera)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
        if (isInPictureInPictureMode) lifecycleScope.launch { expand() }
    }

    override fun onStart() {
        super.onStart()
        center.onScreen(this, true)
    }

    override fun onStop() {
        // A câmera nunca fica ligada sem que a pessoa veja a chamada.
        center.onScreen(this, false)
        super.onStop()
    }

    override fun onDestroy() {
        (application as PhupApp).callFloating = false
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Do Android 12 em diante, o sistema faz isso sozinho.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && waiting == null && center.state.value?.canFloat == true) shrink()
    }

    override fun onPictureInPictureModeChanged(inPicture: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPicture, newConfig)
        floating = inPicture
        (application as PhupApp).callFloating = inPicture
    }

    private val canShrink get() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun window(video: Boolean) = PictureInPictureParams.Builder()
        .setAspectRatio(Rational(9, 16))
        .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAutoEnterEnabled(video).setSeamlessResizeEnabled(false) }
        .build()

    /** Falso se a pessoa proibiu a janelinha nas configurações. */
    private fun shrink() = try {
        canShrink && enterPictureInPictureMode(window(true))
    } catch (_: IllegalStateException) {
        false
    }

    /** O Android entrega o pedido de voltar à janelinha, mas a deixa pequena. Uma tela nova toma o lugar dela. */
    private suspend fun expand() {
        delay(400)
        if (!isInPictureInPictureMode || center.state.value == null) return
        finish()
        application.startActivity(show(this))
    }

    private fun handle(intent: Intent) {
        val chat = intent.getStringExtra(CHAT_ID)
        val video = intent.getBooleanExtra(VIDEO, false)
        when {
            chat != null -> talk(video) { camera -> center.call(chat, video, camera) }
            intent.action == ANSWER -> answer(camera = center.state.value?.video == true)
        }
    }

    private fun answer(camera: Boolean) = talk(camera) { center.answer(it) }

    private fun camera(on: Boolean) {
        val call = center.state.value ?: return
        when {
            !on -> center.camera(false)
            call.phase == Phase.Active && !call.canVideo -> warn("${call.contact.name} precisa atualizar o Phup para usar vídeo.")
            else -> ask(listOf(Manifest.permission.CAMERA)) {
                if (allowed(Manifest.permission.CAMERA)) center.camera(true) else warn(NO_CAMERA)
            }
        }
    }

    /** Sem a câmera a chamada segue, só com a voz deste lado. */
    private fun talk(camera: Boolean, action: (camera: Boolean) -> Unit) {
        ask(listOfNotNull(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA.takeIf { camera })) {
            if (allowed(Manifest.permission.RECORD_AUDIO)) {
                val filming = camera && allowed(Manifest.permission.CAMERA)
                if (camera && !filming) warn(NO_CAMERA)
                action(filming)
            } else {
                warn("Sem o microfone não dá para fazer chamadas. Libere nas configurações do Android.")
                if (center.state.value == null) finish()
            }
        }
    }

    private fun allowed(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun ask(wanted: List<String>, action: () -> Unit) {
        val missing = wanted.filterNot(::allowed)
        if (missing.isEmpty()) return action()
        waiting = action
        permissions.launch(missing.toTypedArray())
    }

    private fun warn(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        private const val CHAT_ID = "ligar_para"
        private const val VIDEO = "com_video"
        private const val NO_CAMERA = "A outra pessoa não vai ver você. Para mudar isso, libere a câmera nas configurações do Android."
        private const val ANSWER = "br.com.kobbo.phup.ATENDER"

        fun show(context: Context): Intent =
            Intent(context, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun answer(context: Context): Intent = show(context).setAction(ANSWER)

        fun call(context: Context, chatId: String, video: Boolean): Intent =
            show(context).putExtra(CHAT_ID, chatId).putExtra(VIDEO, video)
    }
}

private val CallState.canFloat get() = live && phase != Phase.Incoming && (camera || theirCamera)
