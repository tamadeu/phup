package br.com.kobbo.phup.call

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import br.com.kobbo.phup.PhupApp
import br.com.kobbo.phup.ui.CallScreen
import br.com.kobbo.phup.ui.PhupTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Fica fora da tela principal porque aparece por cima do bloqueio, e as conversas não podem ir junto. */
class CallActivity : ComponentActivity() {
    private val center get() = (application as PhupApp).calls

    /** O que fazer quando o microfone for liberado. */
    private var waiting: (() -> Unit)? = null

    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = waiting
        waiting = null
        if (granted) {
            action?.invoke()
        } else {
            Toast.makeText(this, "Sem o microfone não dá para fazer chamadas. Libere nas configurações do Android.", Toast.LENGTH_LONG).show()
            if (center.state.value == null) finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        if (savedInstanceState == null) handle(intent)
        lifecycleScope.launch {
            center.state.collectLatest { call ->
                if (call != null) return@collectLatest
                while (waiting != null) delay(500) // a pergunta do microfone está aberta
                delay(1_000) // a chamada pedida agora ainda vai começar
                finish()
            }
        }
        setContent {
            PhupTheme((application as PhupApp).theme) {
                CallScreen(center, onAnswer = { withMicrophone { center.answer() } })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        val chat = intent.getStringExtra(CHAT_ID)
        when {
            chat != null -> withMicrophone { center.call(chat) }
            intent.action == ANSWER -> withMicrophone { center.answer() }
        }
    }

    private fun withMicrophone(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            waiting = action
            microphone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    companion object {
        private const val CHAT_ID = "ligar_para"
        private const val ANSWER = "br.com.kobbo.phup.ATENDER"

        fun show(context: Context): Intent =
            Intent(context, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun answer(context: Context): Intent = show(context).setAction(ANSWER)

        fun call(context: Context, chatId: String): Intent = show(context).putExtra(CHAT_ID, chatId)
    }
}
