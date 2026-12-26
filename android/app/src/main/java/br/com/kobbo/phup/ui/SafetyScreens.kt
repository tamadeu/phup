package br.com.kobbo.phup.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.ReportDraft
import br.com.kobbo.phup.data.ReportReason

fun Context.openPage(path: String) = open(Intent(Intent.ACTION_VIEW, "$SITE/$path".toUri()))

fun Context.askForHelp() = open(Intent(Intent.ACTION_SENDTO, "mailto:$SUPPORT".toUri()).putExtra(Intent.EXTRA_SUBJECT, "Ajuda com o Phup"))

fun Context.open(intent: Intent) = try {
    startActivity(intent)
} catch (_: ActivityNotFoundException) {
    Toast.makeText(this, "Nenhum app para abrir isso. Procure em $SITE.", Toast.LENGTH_LONG).show()
}

@Composable
fun PrivacyScreen(repository: ChatRepository, onBack: () -> Unit, onDeleteAccount: (suspend () -> Unit)?) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val blocked = chats.map { it.contact }.filter { it.blocked }
    val context = LocalContext.current
    val request = rememberRequest()
    var deleting by rememberSaveable { mutableStateOf(false) }
    GroupPage("Privacidade", onBack) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column {
                SectionTitle("Pessoas bloqueadas")
                Column(Modifier.fillMaxWidth().clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
                    if (blocked.isEmpty()) {
                        Text(
                            "Ninguém. Para bloquear alguém, abra a conversa e toque no nome da pessoa.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = PhupColors.Muted,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                    blocked.forEach { contact ->
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(contact, 40.dp)
                            Text(
                                contact.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton({ request.run { repository.setBlocked(contact.id, false) } }, enabled = !request.busy) { Text("Desbloquear") }
                        }
                    }
                    request.error?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Missed, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                    }
                }
            }
            repository.linkPreviews?.let { previews ->
                val on by previews.enabled.collectAsStateWithLifecycle()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(CardShape)
                        .background(PhupColors.Card)
                        .toggleable(on, role = Role.Switch, onValueChange = previews::enable)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Prévia de links", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Quando você escreve um link, este aparelho abre a página para mostrar o título e a foto. O site vê seu endereço IP, e o Phup não fica sabendo do link.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = PhupColors.Muted,
                        )
                    }
                    Switch(on, onCheckedChange = null)
                }
            }
            Column(Modifier.clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
                ActionRow(PhupIcons.Shield, "Política de privacidade") { context.openPage("privacidade") }
                ActionRow(PhupIcons.Copy, "Termos de uso") { context.openPage("termos") }
                ActionRow(PhupIcons.Alert, "Segurança infantil") { context.openPage("seguranca-infantil") }
            }
            if (onDeleteAccount != null) {
                Column(Modifier.clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
                    ActionRow(PhupIcons.Trash, "Excluir conta", danger = true) { deleting = true }
                }
            }
        }
    }
    if (deleting && onDeleteAccount != null) {
        ConfirmDialog(
            title = "Excluir sua conta?",
            text = "Seu e-mail, nome, usuário, backup e momentos são apagados do servidor, e as conversas somem deste aparelho. " +
                "O que você já enviou continua com quem recebeu. Não dá para desfazer.",
            action = "Excluir para sempre",
            onDismiss = { deleting = false },
            onConfirm = onDeleteAccount,
        )
    }
}

@Composable
fun BlockDialog(contact: Contact, repository: ChatRepository, onDismiss: () -> Unit) {
    if (contact.blocked) {
        ConfirmDialog(
            title = "Desbloquear ${contact.name}?",
            text = "Vocês voltam a poder conversar e ligar. O que essa pessoa mandou enquanto estava bloqueada não chega.",
            action = "Desbloquear",
            onDismiss = onDismiss,
        ) { repository.setBlocked(contact.id, false) }
    } else {
        ConfirmDialog(
            title = "Bloquear ${contact.name}?",
            text = "As mensagens, os momentos e as chamadas dessa pessoa deixam de chegar, e ela não consegue colocar você em grupos. " +
                "Ela não é avisada. Nos grupos em que vocês dois já estão, as mensagens continuam aparecendo.",
            action = "Bloquear",
            onDismiss = onDismiss,
        ) { repository.setBlocked(contact.id, true) }
    }
}

/** Denunciar uma pessoa, ou uma mensagem dela quando há [messageId]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportSheet(
    repository: ChatRepository,
    chatId: String,
    name: String,
    userId: String? = null,
    messageId: String? = null,
    /** Só em conversas a dois. */
    canBlock: Boolean = false,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val request = rememberRequest()
    var reason by rememberSaveable { mutableStateOf<ReportReason?>(null) }
    var details by rememberSaveable { mutableStateOf("") }
    var recent by rememberSaveable { mutableStateOf(false) }
    var block by rememberSaveable { mutableStateOf(canBlock) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(
                if (messageId != null) "Denunciar mensagem de $name" else "Denunciar $name",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            ReportReason.entries.forEach { option ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(reason == option, role = Role.RadioButton) { reason = option }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(reason == option, onClick = null)
                    Text(option.label, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (reason == ReportReason.ChildSafety) {
                Text(
                    "Se uma criança está em perigo agora, ligue 190. O Disque 100 recebe denúncias de graça, a qualquer hora.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = PhupColors.Missed,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            OutlinedTextField(
                details, { details = it.take(1_000) },
                label = { Text("O que aconteceu? (opcional)") },
                minLines = 2,
                maxLines = 5,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (messageId == null) CheckRow("Mostrar as últimas 5 mensagens dessa pessoa", recent) { recent = it }
            if (canBlock) CheckRow("Bloquear também", block) { block = it }
            Text(
                when {
                    messageId != null -> "A equipe do Phup vai ver esta mensagem, seu nome e o da pessoa denunciada. O resto da conversa continua cifrado."
                    recent -> "A equipe do Phup vai ver essas mensagens, seu nome e o da pessoa denunciada. Fotos e áudios não são enviados."
                    else -> "A equipe do Phup vai ver o que você escreveu, seu nome e o da pessoa denunciada. As conversas continuam cifradas."
                } + " A pessoa não é avisada.",
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.Muted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            request.error?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Missed, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                PhupButton("Enviar denúncia", enabled = reason != null, busy = request.busy) {
                    request.run {
                        repository.report(ReportDraft(chatId, userId, messageId, reason!!, details.trim(), recent))
                        if (canBlock && block) repository.setBlocked(chatId, true)
                        Toast.makeText(context, "Denúncia enviada. Obrigado por avisar.", Toast.LENGTH_LONG).show()
                        onDismiss()
                    }
                }
            }
        }
    }
}

@Composable
fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
