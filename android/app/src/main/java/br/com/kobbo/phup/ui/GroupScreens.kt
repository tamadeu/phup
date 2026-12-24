package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.GroupMember
import br.com.kobbo.phup.data.MAX_TITLE

@Composable
fun GroupPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(PhupColors.Header).statusBarsPadding().imePadding()) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(PhupIcons.Back, "Voltar", onBack)
            PageTitle(title)
        }
        content()
    }
}

@Composable
fun NewGroupScreen(repository: ChatRepository, onBack: () -> Unit, onCreated: (String) -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    GroupPage("Novo grupo", onBack) {
        PeopleChooser(
            repository = repository,
            hidden = emptySet(),
            action = "Criar grupo",
            ready = title.isNotBlank(),
            onDone = { onCreated(repository.createGroup(title, it)) },
        ) {
            PhupField(
                title, { title = it.take(MAX_TITLE) }, "Nome do grupo",
                capitalization = KeyboardCapitalization.Sentences,
            )
        }
    }
}

@Composable
fun AddPeopleScreen(repository: ChatRepository, chatId: String, onBack: () -> Unit) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val group = chats.find { it.contact.id == chatId }?.group ?: return
    GroupPage("Adicionar pessoas", onBack) {
        PeopleChooser(
            repository = repository,
            hidden = group.members.mapNotNull { it.username }.toSet(),
            action = "Adicionar",
            ready = true,
            onDone = {
                repository.addMembers(chatId, it)
                onBack()
            },
        )
    }
}

/** Escolhe entre as pessoas com quem já existe conversa, ou pelo nome de usuário. */
@Composable
private fun ColumnScope.PeopleChooser(
    repository: ChatRepository,
    hidden: Set<String>,
    action: String,
    ready: Boolean,
    onDone: suspend (List<String>) -> Unit,
    top: @Composable () -> Unit = {},
) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var typed by rememberSaveable { mutableStateOf("") }
    val request = rememberRequest()
    val known = chats.map { it.contact }
        .filter { !it.isGroup && it.username != null && it.username !in hidden }
        .sortedBy { it.name.lowercase() }
    val names = known.mapNotNull { it.username }
    // Quem foi escolhido pelo nome de usuário entra na lista e pode ser desmarcado.
    val extra = chosen.filter { it !in names }.map { Contact(it, "@$it", avatar = null, username = it) }

    fun addTyped() {
        val username = typed.trim().removePrefix("@").lowercase()
        if (username.isNotEmpty() && username !in chosen && username !in hidden) chosen = chosen + username
        typed = ""
    }

    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            Modifier.clip(CardShape).background(Color.White).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            top()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    PhupField(typed, {
                        typed = it
                        request.clearError()
                    }, "Usuário da pessoa", placeholder = "@usuario")
                }
                RoundButton(
                    PhupIcons.Plus, "Incluir usuário", ::addTyped, Modifier.padding(top = 6.dp), size = 48.dp,
                    background = PhupColors.Soft, tint = PhupColors.Accent,
                )
            }
        }
        if (known.isNotEmpty() || extra.isNotEmpty()) {
            Column {
                SectionTitle(if (chosen.isEmpty()) "Pessoas" else "Pessoas, ${chosen.size} escolhida${if (chosen.size == 1) "" else "s"}")
                Column(Modifier.clip(CardShape).background(Color.White).padding(vertical = 4.dp)) {
                    (extra + known).forEach { contact ->
                        val username = contact.username!!
                        PersonChoice(contact, username in chosen) {
                            request.clearError()
                            chosen = if (it) chosen + username else chosen - username
                        }
                    }
                }
            }
        }
    }
    Column(
        Modifier.background(Color.White, SheetShape).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        request.error?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.Missed,
            )
        }
        val someone = chosen.isNotEmpty() || typed.isNotBlank()
        PhupButton(action, enabled = ready && someone, busy = request.busy) {
            addTyped()
            request.run { onDone(chosen) }
        }
    }
}

@Composable
fun PersonChoice(contact: Contact, chosen: Boolean, detail: String? = "@${contact.username}".takeIf { it != contact.name }, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(chosen, role = Role.Checkbox, onValueChange = onChange)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(contact, 42.dp)
        Column(Modifier.weight(1f)) {
            Text(contact.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
            }
        }
        Checkbox(chosen, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = PhupColors.Accent))
    }
}

@Composable
fun GroupInfoScreen(
    repository: ChatRepository,
    chatId: String,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onOpenChat: (String) -> Unit,
) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val chat = chats.find { it.contact.id == chatId } ?: return
    val group = chat.group ?: return
    var changingPhoto by rememberSaveable { mutableStateOf(false) }
    PortraitSheet(changingPhoto, chat.contact.photo != null, onDismiss = { changingPhoto = false }) { repository.setGroupPhoto(chatId, it) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }

    var viewing by remember { mutableStateOf<Pair<String, String>?>(null) }
    GroupPage("Grupo", onBack) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(
                    chat.contact, 60.dp,
                    if (group.left) Modifier else Modifier.clickable(onClickLabel = "Mudar a foto") { changingPhoto = true },
                )
                Column(Modifier.weight(1f)) {
                    Text(chat.contact.name, style = MaterialTheme.typography.titleLarge, color = PhupColors.OnHeader)
                    Text(
                        when {
                            group.left -> "Você não está mais neste grupo"
                            group.members.size == 1 -> "Só você"
                            else -> "${group.members.size} pessoas"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = PhupColors.OnHeaderMuted,
                    )
                }
                if (!group.left) RoundButton(PhupIcons.Pencil, "Mudar nome", { renaming = true }, background = PhupColors.Field)
            }
            if (!group.left) {
                Column(Modifier.clip(CardShape).background(Color.White).padding(vertical = 4.dp)) {
                    ActionRow(PhupIcons.Camera, "Foto do grupo") { changingPhoto = true }
                }
            }
            Column {
                SectionTitle("Pessoas")
                Column(Modifier.clip(CardShape).background(Color.White).padding(vertical = 4.dp)) {
                    if (group.iAmAdmin) ActionRow(PhupIcons.Plus, "Adicionar pessoas", onClick = onAdd)
                    group.members.forEach { member -> MemberRow(member) { selectedId = member.id } }
                }
            }
            SharedPhotos(chat) { path, caption -> viewing = path to caption }
            if (!group.left) {
                Column(Modifier.clip(CardShape).background(Color.White).padding(vertical = 4.dp)) {
                    ActionRow(PhupIcons.Exit, "Sair do grupo", danger = true) { leaving = true }
                }
            }
            Text(
                "As mensagens são criptografadas de ponta a ponta. Quem entra não vê o que veio antes, " +
                    "e quem sai não vê o que vem depois. O servidor sabe quem participa, mas não o nome do grupo.",
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.OnHeaderMuted,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 16.dp),
            )
        }
    }

    viewing?.let { (path, caption) -> PhotoViewer(path, caption) { viewing = null } }
    if (renaming) {
        RenameDialog(chat.contact.name, onDismiss = { renaming = false }) {
            renaming = false
            repository.renameGroup(chatId, it)
        }
    }
    if (leaving) {
        ConfirmDialog(
            title = "Sair do grupo?",
            text = "Você deixa de receber as mensagens. O que já chegou continua neste aparelho.",
            action = "Sair",
            onDismiss = { leaving = false },
        ) { repository.leaveGroup(chatId) }
    }
    group.members.find { it.id == selectedId && !it.isMe }?.let { member ->
        MemberSheet(repository, chatId, member, canManage = group.iAmAdmin, onOpenChat) { selectedId = null }
    }
}

@Composable
private fun MemberRow(member: GroupMember, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !member.isMe, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(Contact(member.id, member.name, avatar = null, photo = member.photo), 42.dp)
        Column(Modifier.weight(1f)) {
            Text(
                if (member.isMe) "${member.name} (você)" else member.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            member.username?.let { Text("@$it", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted) }
        }
        if (member.admin) Text("Administra", style = MaterialTheme.typography.labelMedium, color = PhupColors.Accent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemberSheet(
    repository: ChatRepository,
    chatId: String,
    member: GroupMember,
    canManage: Boolean,
    onOpenChat: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val request = rememberRequest()
    var showingCode by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var reporting by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Text(member.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        request.error?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.Missed,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            if (request.busy) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = PhupColors.Accent)
                }
            } else {
                member.username?.let { username ->
                    ActionRow(PhupIcons.Chat, "Conversar") {
                        request.run {
                            val id = repository.startChat(username)
                            onDismiss()
                            onOpenChat(id)
                        }
                    }
                }
                ActionRow(PhupIcons.Shield, "Código de segurança") { showingCode = true }
                if (canManage && !member.admin) {
                    ActionRow(PhupIcons.Person, "Tornar administrador") {
                        request.run {
                            repository.makeAdmin(chatId, member.id)
                            onDismiss()
                        }
                    }
                }
                if (canManage) ActionRow(PhupIcons.Trash, "Remover do grupo", danger = true) { removing = true }
                ActionRow(PhupIcons.Alert, "Denunciar", danger = true) { reporting = true }
            }
        }
    }
    if (showingCode) {
        SecurityDialog(member.name, repository.securityCode(chatId, member.id)) { showingCode = false }
    }
    if (reporting) {
        ReportSheet(repository, chatId, member.name, userId = member.id) {
            reporting = false
            onDismiss()
        }
    }
    if (removing) {
        ConfirmDialog(
            title = "Remover ${member.name}?",
            text = "Essa pessoa deixa de receber as próximas mensagens do grupo.",
            action = "Remover",
            onDismiss = { removing = false },
        ) {
            repository.removeMember(chatId, member.id)
            onDismiss()
        }
    }
}

@Composable
fun ActionRow(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) PhupColors.Missed else PhupColors.Accent
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.titleMedium, color = if (danger) color else PhupColors.Ink)
    }
}

/** Fecha sozinha quando dá certo; se o servidor recusar, mostra o motivo. */
@Composable
fun ConfirmDialog(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: suspend () -> Unit) {
    val request = rememberRequest()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = { Text(request.error ?: text, color = if (request.error != null) PhupColors.Missed else PhupColors.Ink) },
        confirmButton = {
            TextButton(
                onClick = {
                    request.run {
                        onConfirm()
                        onDismiss()
                    }
                },
                enabled = !request.busy,
            ) { Text(action, color = PhupColors.Missed) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var title by rememberSaveable { mutableStateOf(current.take(MAX_TITLE)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nome do grupo", style = MaterialTheme.typography.titleLarge) },
        text = {
            PhupField(title, { title = it.take(MAX_TITLE) }, "Nome", capitalization = KeyboardCapitalization.Sentences)
        },
        confirmButton = {
            TextButton({ onRename(title) }, enabled = title.isNotBlank() && title.trim() != current) { Text("Salvar") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}
