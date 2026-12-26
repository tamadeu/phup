package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.Profile

/** A câmera procurando um QR code. Cuida da permissão e entrega cada leitura, repetida enquanto o código estiver à vista. */
@Composable
expect fun QrCamera(modifier: Modifier, onRead: (String) -> Unit)

@Composable
fun MyCodeScreen(me: Profile, onBack: () -> Unit, onScan: () -> Unit) {
    val username = me.username ?: return
    val platform = rememberPlatform()
    GroupPage("Meu QR code", onBack) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                Modifier.widthIn(max = 340.dp).fillMaxWidth().clip(CardShape).background(Color.White).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MyAvatar(me, 64)
                Text(me.name, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleLarge, color = PhupColors.Ink, textAlign = TextAlign.Center)
                Text("@$username", style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
                QrCode(personLink(username), "QR code de @$username", Modifier.padding(top = 8.dp).fillMaxWidth())
            }
            Text(
                "Quem ler este código pode abrir uma conversa com você.",
                style = MaterialTheme.typography.bodyLarge,
                color = PhupColors.OnHeaderMuted,
                textAlign = TextAlign.Center,
            )
            Column(Modifier.widthIn(max = 340.dp)) {
                PhupButton("Compartilhar", enabled = true, busy = false) { platform.shareCode(username) }
                TextButton(onScan, Modifier.fillMaxWidth()) {
                    Text("Ler o código de alguém", style = MaterialTheme.typography.titleMedium, color = PhupColors.HeaderIcon)
                }
            }
        }
    }
}

/** Ler o código de alguém já abre a conversa. */
@Composable
fun ScanScreen(startChat: suspend (String) -> String, onBack: () -> Unit, onStarted: (String) -> Unit) {
    val request = rememberRequest()
    var last by remember { mutableStateOf<String?>(null) }
    val foreign = last?.let { personIn(it) == null } == true
    GroupPage("Ler QR code", onBack) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            QrCamera(Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(1f).clip(CardShape)) { text ->
                // A câmera lê o mesmo código várias vezes por segundo.
                if (!request.busy && text != last) {
                    last = text
                    request.clearError()
                    personIn(text)?.let { request.run { onStarted(startChat(it)) } }
                }
            }
            Text(
                when {
                    request.busy -> "Abrindo a conversa..."
                    request.error != null -> request.error.orEmpty()
                    foreign -> "Este código não é do Phup. Peça o que aparece em Você > Meu QR code."
                    else -> "Aponte para o código que a outra pessoa vê em Você > Meu QR code."
                },
                style = MaterialTheme.typography.bodyLarge,
                color = PhupColors.OnHeader,
                textAlign = TextAlign.Center,
            )
            if (request.error != null) {
                TextButton({
                    request.clearError()
                    last = null
                }) { Text("Ler de novo", style = MaterialTheme.typography.titleMedium, color = PhupColors.HeaderIcon) }
            }
        }
    }
}

/** Para um endereço aberto fora do app: qualquer site pode ter um, então a conversa só abre se a pessoa quiser. */
@Composable
fun OpenPersonDialog(username: String, startChat: suspend (String) -> String, onDismiss: () -> Unit, onStarted: (String) -> Unit) {
    val request = rememberRequest()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Conversar com @$username?", style = MaterialTheme.typography.titleLarge) },
        text = { Text(request.error ?: "O Phup vai abrir uma conversa entre vocês.", color = if (request.error != null) PhupColors.Missed else PhupColors.Ink) },
        confirmButton = {
            TextButton({ request.run { onStarted(startChat(username)) } }, enabled = !request.busy) { Text("Abrir conversa", color = PhupColors.Accent) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar", color = PhupColors.Accent) } },
    )
}
