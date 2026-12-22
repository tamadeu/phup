package br.com.kobbo.phup

import android.app.Application
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.FakeChatRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class PhupApp : Application() {
    // Trocar por uma implementação de rede quando o servidor existir.
    val chatRepository: ChatRepository by lazy {
        FakeChatRepository(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }
}
