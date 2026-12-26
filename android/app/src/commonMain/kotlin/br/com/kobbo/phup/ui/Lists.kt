package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.Chat
import br.com.kobbo.phup.data.ChatList
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.MAX_LISTS
import br.com.kobbo.phup.data.MAX_LIST_NAME
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

// Os ids das listas da pessoa são UUIDs, então estes não se confundem com nenhum.
const val ALL = "tudo"
const val GROUPS = "grupos"
const val FAVORITES = "favoritos"

/** Tocar de novo na lista aberta a edita. */
@Composable
fun ListChips(chats: List<Chat>, lists: List<ChatList>, selected: String, onSelect: (String) -> Unit, onEdit: (String?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Chip("Tudo", selected == ALL) { onSelect(ALL) }
        if (selected == FAVORITES || chats.any { it.favorite }) {
            Chip("Favoritos", selected == FAVORITES, unread = chats.count { it.favorite && it.unread > 0 }) { onSelect(FAVORITES) }
        }
        Chip("Grupos", selected == GROUPS) { onSelect(GROUPS) }
        lists.forEach { list ->
            val open = selected == list.id
            Chip(
                list.name, open,
                unread = chats.count { it.contact.id in list.chats && it.unread > 0 },
                icon = PhupIcons.Pencil.takeIf { open }, action = if (open) "Editar lista" else null,
            ) { if (open) onEdit(list.id) else onSelect(list.id) }
        }
        if (lists.size < MAX_LISTS) {
            Chip(if (lists.isEmpty()) "Nova lista" else null, false, icon = PhupIcons.Plus, action = "Nova lista") { onEdit(null) }
        }
    }
}

@Composable
private fun Chip(label: String?, open: Boolean, unread: Int = 0, icon: ImageVector? = null, action: String? = null, onClick: () -> Unit) {
    val color = if (open) PhupColors.OnAction else PhupColors.OnHeader
    Row(
        Modifier
            .clip(CircleShape)
            .background(if (open) PhupColors.Action else PhupColors.Field)
            .clickable(role = Role.Tab, onClickLabel = action, onClick = onClick)
            .semantics { selected = open }
            .heightIn(min = 36.dp)
            .padding(horizontal = if (label == null) 10.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null && !open) Icon(icon, contentDescription = action.takeIf { label == null }, tint = color, modifier = Modifier.size(16.dp))
        if (label != null) Text(label, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
        if (unread > 0) Text("$unread", style = MaterialTheme.typography.labelMedium, color = if (open) color else PhupColors.HeaderIcon)
        if (icon != null && open) Icon(icon, contentDescription = action, tint = color, modifier = Modifier.size(14.dp))
    }
}

/** Cria ou edita uma lista. */
@OptIn(ExperimentalUuidApi::class)
@Composable
fun ListScreen(repository: ChatRepository, id: String?, chatId: String?, onBack: () -> Unit) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val before = remember { repository.lists.value.find { it.id == id } }
    var name by rememberSaveable { mutableStateOf(before?.name.orEmpty()) }
    var chosen by rememberSaveable { mutableStateOf((before?.chats.orEmpty() + listOfNotNull(chatId)).toList()) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    // A ordem não muda enquanto a pessoa escolhe.
    val first = remember { chosen.toSet() }
    GroupPage(if (before == null) "Nova lista" else "Editar lista", onBack) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.clip(CardShape).background(Color.White).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PhupField(name, { name = it.take(MAX_LIST_NAME) }, "Nome da lista", placeholder = "Família, trabalho…", capitalization = KeyboardCapitalization.Sentences)
                Text("Só você vê suas listas.", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
            }
            Column {
                SectionTitle("Conversas")
                Column(Modifier.clip(CardShape).background(Color.White).padding(vertical = 4.dp)) {
                    chats.map { it.contact }.sortedWith(compareBy({ it.id !in first }, { it.name.lowercase() })).forEach { contact ->
                        val detail = if (contact.isGroup) "Grupo" else if (contact.isSelf) "Recados para você" else contact.username?.let { "@$it" }
                        PersonChoice(contact, contact.id in chosen, detail) { chosen = if (it) chosen + contact.id else chosen - contact.id }
                    }
                }
            }
            if (before != null) {
                Column(Modifier.clip(CardShape).background(Color.White).padding(vertical = 4.dp)) {
                    ActionRow(PhupIcons.Trash, "Apagar lista", danger = true) { deleting = true }
                }
            }
        }
        Column(Modifier.background(Color.White, SheetShape).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 14.dp)) {
            PhupButton("Salvar", enabled = name.isNotBlank(), busy = false) {
                repository.saveList(ChatList(before?.id ?: Uuid.random().toString(), name, chosen.toSet()))
                onBack()
            }
        }
    }
    if (deleting && before != null) {
        ConfirmDialog(
            title = "Apagar a lista ${before.name}?",
            text = "As conversas continuam no Phup.",
            action = "Apagar",
            onDismiss = { deleting = false },
        ) {
            repository.deleteList(before.id)
            onBack()
        }
    }
}
