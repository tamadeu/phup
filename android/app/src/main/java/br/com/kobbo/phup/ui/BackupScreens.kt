package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.backupPasswordProblem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm")

private fun whenSaved(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(WHEN)

@Composable
private fun BackupCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.clip(CardShape).background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
fun BackupScreen(repository: ChatRepository, onBack: () -> Unit, onRestore: () -> Unit) {
    val status by repository.backup.collectAsStateWithLifecycle()
    var changing by rememberSaveable { mutableStateOf(false) }
    var stopping by rememberSaveable { mutableStateOf(false) }
    val request = rememberRequest()
    GroupPage("Backup", onBack) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (status.enabled) {
                BackupCard {
                    Text("Backup ligado", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Última cópia em ${whenSaved(status.savedAt)}. O Phup repete uma vez por dia, quando você abre o app.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    request.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Missed) }
                    PhupButton("Fazer agora", enabled = true, busy = request.busy) { request.run { repository.backupNow() } }
                }
                Column(Modifier.clip(CardShape).background(Color.White).padding(vertical = 4.dp)) {
                    ActionRow(PhupIcons.Shield, "Mudar a senha") { changing = true }
                    ActionRow(PhupIcons.Trash, "Desligar e apagar a cópia", danger = true) { stopping = true }
                }
            } else {
                status.remoteAt?.let { at ->
                    BackupCard {
                        Text("Há uma cópia no servidor", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Ela é de ${whenSaved(at)}. Ligar um backup novo aqui apaga essa cópia.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        PhupButton("Restaurar conversas", enabled = true, busy = false, onClick = onRestore)
                    }
                }
                BackupCard {
                    Text(if (status.remoteAt == null) "Guarde suas conversas" else "Ligar um backup novo", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Hoje elas existem só neste aparelho. Com o backup, você entra em um celular novo e recupera as mensagens de texto.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    NewPassword("Ligar backup") { repository.enableBackup(it) }
                }
            }
            Text(
                "A cópia é cifrada aqui com a sua senha antes de ir para o servidor, que não consegue abri-la. " +
                    "Se você esquecer a senha, ninguém recupera a cópia. Fotos e áudios das conversas não entram.",
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.OnHeaderMuted,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
    if (changing) {
        AlertDialog(
            onDismissRequest = { changing = false },
            title = { Text("Mudar a senha", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NewPassword("Salvar senha") {
                        repository.changeBackupPassword(it)
                        changing = false
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ changing = false }) { Text("Cancelar") } },
        )
    }
    if (stopping) {
        ConfirmDialog(
            title = "Desligar o backup?",
            text = "A cópia que está no servidor será apagada. As conversas continuam neste aparelho.",
            action = "Desligar",
            onDismiss = { stopping = false },
        ) { repository.disableBackup() }
    }
}

/** Dois campos iguais: um erro de digitação aqui só apareceria na hora de restaurar. */
@Composable
private fun NewPassword(action: String, onDone: suspend (String) -> Unit) {
    // A senha não vai para o estado salvo pelo Android, que pode parar no disco.
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val request = rememberRequest()
    val problem = when {
        password.isEmpty() -> null
        else -> backupPasswordProblem(password)
    }
    PhupField(password, { password = it }, "Senha do backup", keyboard = KeyboardType.Password, secret = true, error = problem)
    PhupField(
        again, { again = it }, "Repita a senha", keyboard = KeyboardType.Password, secret = true,
        error = request.error ?: "As senhas estão diferentes.".takeIf { again.length >= password.length && again != password },
    )
    PhupButton(action, enabled = password.isNotEmpty() && problem == null && again == password, busy = request.busy) {
        request.run { onDone(password) }
    }
}

/** Oferecida ao entrar em um aparelho novo, e também em Você > Backup. */
@Composable
fun RestoreScreen(repository: ChatRepository, onClose: () -> Unit) {
    val status by repository.backup.collectAsStateWithLifecycle()
    var password by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    val request = rememberRequest()
    val skip = {
        repository.skipRestore()
        onClose()
    }
    GroupPage("Restaurar conversas", skip) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BackupCard {
                Text(
                    "Encontramos uma cópia das suas conversas" + (status.remoteAt?.let { ", de ${whenSaved(it)}." } ?: "."),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text("Digite a senha que você criou para o backup. Ela não é o código do e-mail.", style = MaterialTheme.typography.bodyMedium)
                PhupField(
                    password,
                    {
                        password = it
                        wrong = false
                        request.clearError()
                    },
                    "Senha do backup", keyboard = KeyboardType.Password, secret = true,
                    error = if (wrong) "Senha errada." else request.error,
                )
                PhupButton("Restaurar", enabled = password.isNotEmpty(), busy = request.busy) {
                    request.run { if (repository.restoreBackup(password)) onClose() else wrong = true }
                }
                TextButton(skip, Modifier.align(Alignment.CenterHorizontally), enabled = !request.busy) { Text("Agora não") }
            }
            Text(
                "Se pular, a cópia continua no servidor e você pode restaurar depois em Você > Backup.",
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.OnHeaderMuted,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}
