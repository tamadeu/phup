package br.com.kobbo.phup.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.Call
import br.com.kobbo.phup.data.CallDirection
import br.com.kobbo.phup.data.Chat
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.Delivery
import br.com.kobbo.phup.data.Moment
import br.com.kobbo.phup.data.Profile
import br.com.kobbo.phup.push.Notifier

@Composable
fun HomeScreen(
    repository: ChatRepository,
    onOpenChat: (String) -> Unit,
    onCall: (String) -> Unit,
    onLogout: (() -> Unit)?,
    onOpenMoment: (Int) -> Unit,
) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.Chats) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val backdrop = rememberBackdrop()

    BackHandler(enabled = tab != Tab.Chats) { tab = Tab.Chats }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
            when (tab) {
                Tab.Chats -> ChatsTab(chats, onOpenChat)
                Tab.Moments -> MomentsTab(repository.me, repository.moments, onOpenMoment)
                Tab.Calls -> CallsTab(repository.calls, onCall)
                Tab.You -> YouTab(repository.me, onLogout)
            }
        }
        GlassTabBar(
            backdrop = backdrop,
            selected = tab,
            onSelect = { tab = it },
            onAction = { if (tab == Tab.Chats || tab == Tab.Calls) picking = true else context.notReady() },
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
        )
    }

    if (picking) {
        ContactPicker(
            title = tab.action,
            contacts = chats.map { it.contact }.filterNot { it.isSelf }.sortedBy { it.name },
            self = if (tab == Tab.Chats && !repository.demo) repository.me else null,
            onSelf = {
                picking = false
                onOpenChat(repository.openSelfChat())
            },
            startChat = if (tab == Tab.Chats && !repository.demo) repository::startChat else null,
            onStarted = {
                picking = false
                onOpenChat(it)
            },
            onDismiss = { picking = false },
            onPick = {
                picking = false
                if (tab == Tab.Calls) onCall(it.id) else onOpenChat(it.id)
            },
        )
    }
}

/** Espaço para o fim da lista não ficar preso embaixo da barra de vidro. */
@Composable
private fun listPadding(top: Int = 0) = PaddingValues(
    top = top.dp,
    bottom = 104.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
)

// Conversas

private enum class ChatFilter(val label: String, val accepts: (Chat) -> Boolean) {
    All("Todas", { true }),
    Unread("Não lidas", { it.unread > 0 }),
    Groups("Grupos", { it.contact.isGroup }),
}

@Composable
private fun ChatsTab(chats: List<Chat>, onOpenChat: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(ChatFilter.All) }
    val visible = chats.filter { filter.accepts(it) && it.contact.name.contains(query.trim(), ignoreCase = true) }
    val context = LocalContext.current

    TabPage(
        header = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PageTitle("Phup")
                    RoundButton(PhupIcons.Camera, "Abrir câmera", { context.notReady() }, background = PhupColors.WineLight)
                }
                SearchField(query) { query = it }
            }
        },
    ) {
        Column {
            Row(
                Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChatFilter.entries.forEach { FilterPill(it.label, it == filter) { filter = it } }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding()) {
                items(visible, key = { it.contact.id }) { chat ->
                    ChatRow(chat, { onOpenChat(chat.contact.id) }, Modifier.animateItem())
                }
                if (visible.isEmpty()) {
                    item {
                        Text(
                            if (chats.isEmpty()) {
                                "Suas conversas aparecem aqui. Toque em + e escreva o usuário de alguém."
                            } else {
                                "Nenhuma conversa por aqui. Tente outro nome ou filtro."
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = PhupColors.Muted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
        cursorBrush = SolidColor(PhupColors.Mango),
        modifier = Modifier.fillMaxWidth(),
    ) { field ->
        Row(
            Modifier.heightIn(min = 48.dp).clip(CircleShape).background(PhupColors.WineLight).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PhupIcons.Search, contentDescription = null, tint = PhupColors.OnWineMuted, modifier = Modifier.size(20.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text("Buscar pessoas e grupos", style = MaterialTheme.typography.bodyLarge, color = PhupColors.OnWineMuted)
                }
                field()
            }
        }
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(if (selected) PhupColors.Wine else PhupColors.Blush)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) Color.White else PhupColors.Wine)
    }
}

@Composable
private fun ChatRow(chat: Chat, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val last = chat.messages.lastOrNull()
    val unread = chat.unread > 0
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(chat.contact, 54.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    chat.contact.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    chat.listTime,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (unread) PhupColors.Unread else PhupColors.Muted,
                )
            }
            Row(
                Modifier.heightIn(min = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (last?.mine == true && !chat.contact.isSelf) {
                    Ticks(last.delivery, read = PhupColors.Magenta, delivered = Color(0xFF8A707B))
                }
                Text(
                    chat.preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (unread) PhupColors.Ink else PhupColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (unread) UnreadBadge(chat.unread)
            }
        }
    }
}

@Composable
fun Ticks(delivery: Delivery, read: Color, delivered: Color) {
    val (icon, label) = when (delivery) {
        Delivery.Pending -> PhupIcons.Clock to "Enviando"
        Delivery.Failed -> PhupIcons.Alert to "Não enviada"
        Delivery.Sent -> PhupIcons.Tick to "Enviada"
        Delivery.Delivered -> PhupIcons.Ticks to "Entregue"
        Delivery.Read -> PhupIcons.Ticks to "Lida"
    }
    Icon(
        icon,
        contentDescription = label,
        tint = if (delivery == Delivery.Read) read else delivered,
        modifier = Modifier.size(18.dp),
    )
}

@Composable
private fun UnreadBadge(count: Int) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 22.dp)
            .widthIn(min = 22.dp)
            .clip(CircleShape)
            .background(PhupColors.Mango)
            .padding(horizontal = 7.dp),
    ) {
        Text("$count", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PhupColors.Ink)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactPicker(
    title: String,
    contacts: List<Contact>,
    self: Profile?,
    onSelf: () -> Unit,
    startChat: (suspend (String) -> String)?,
    onStarted: (String) -> Unit,
    onDismiss: () -> Unit,
    onPick: (Contact) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        if (startChat != null) UsernameField(startChat, onStarted)
        LazyColumn {
            if (self != null) {
                item(key = "você") {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onSelf).padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MyAvatar(self, 48)
                        Column {
                            Text("${self.name} (você)", style = MaterialTheme.typography.titleMedium)
                            Text("Recados para você", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
                        }
                    }
                }
            }
            items(contacts, key = { it.id }) { contact ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(contact) }.padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(contact, 48.dp)
                    Text(contact.name, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun UsernameField(startChat: suspend (String) -> String, onStarted: (String) -> Unit) {
    var username by rememberSaveable { mutableStateOf("") }
    val request = rememberRequest()
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PhupField(username, { username = it }, "Usuário da pessoa", placeholder = "@usuario", error = request.error)
        PhupButton("Abrir conversa", enabled = username.isNotBlank(), busy = request.busy) {
            request.run { onStarted(startChat(username)) }
        }
    }
}

// Momentos

@Composable
private fun MomentsTab(me: Profile, moments: List<Moment>, onOpen: (Int) -> Unit) {
    val context = LocalContext.current
    TabPage(header = { PageTitle("Momentos") }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(listPadding(top = 20))) {
            Row(
                Modifier
                    .padding(horizontal = 20.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(PhupColors.Blush)
                    .clickable { context.notReady() }
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MyAvatar(me, 54)
                Column {
                    Text("Seu momento", style = MaterialTheme.typography.titleMedium)
                    Text("Some em 24 horas", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
                }
            }
            if (moments.isEmpty()) {
                EmptyText("Os momentos dos seus contatos vão aparecer aqui em uma próxima versão.")
                return@Column
            }
            Text(
                "Novidades",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 12.dp),
            )
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(2) { column ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        moments.forEachIndexed { index, moment ->
                            if (index % 2 == column) MomentCard(moment) { onOpen(index) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MomentCard(moment: Moment, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(moment.height.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClickLabel = "Ver momento", onClick = onClick),
    ) {
        Image(painterResource(moment.image), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(8.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color.White)
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(moment.contact, 34.dp)
            Column {
                Text(moment.contact.name.substringBefore(' '), style = MaterialTheme.typography.labelLarge)
                Text(moment.age, style = MaterialTheme.typography.labelSmall, color = PhupColors.Muted)
            }
        }
    }
}

@Composable
fun MomentScreen(moment: Moment, onClose: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(PhupColors.Wine).clickable(onClickLabel = "Fechar", onClick = onClose),
    ) {
        Image(painterResource(moment.image), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(16.dp)
                .clip(CircleShape)
                .background(Color.White)
                .padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(moment.contact, 44.dp)
            Column {
                Text(moment.contact.name, style = MaterialTheme.typography.titleMedium)
                Text(moment.age, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
            }
        }
    }
}

// Chamadas

@Composable
private fun CallsTab(calls: List<Call>, onCall: (String) -> Unit) {
    TabPage(header = { PageTitle("Chamadas") }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(top = 14)) {
            if (calls.isEmpty()) item { EmptyText("As chamadas chegam em uma próxima versão.") }
            items(calls) { call ->
                val missed = call.direction == CallDirection.Missed
                val kind = if (call.video) "Vídeo" else call.direction.label
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 9.dp, bottom = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(call.contact, 52.dp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            call.contact.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = if (missed) PhupColors.Missed else PhupColors.Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "$kind, ${call.time}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (missed) PhupColors.Missed else PhupColors.Muted,
                        )
                    }
                    RoundButton(
                        icon = if (call.video) PhupIcons.Video else PhupIcons.Phone,
                        label = "Ligar para ${call.contact.name}",
                        onClick = { onCall(call.contact.id) },
                        background = PhupColors.Blush,
                        tint = PhupColors.Wine,
                    )
                }
            }
        }
    }
}

// Você

@Composable
private fun MyAvatar(me: Profile, size: Int) = Avatar(Contact("eu", me.name, me.avatar), size.dp)

@Composable
private fun EmptyText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = PhupColors.Muted,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
    )
}

@Composable
private fun YouTab(me: Profile, onLogout: (() -> Unit)?) {
    var leaving by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    TabPage(
        header = {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                MyAvatar(me, 84)
                Column {
                    PageTitle(me.name)
                    Text(me.username?.let { "@$it" } ?: "Escrevendo, respondo logo", style = MaterialTheme.typography.bodyLarge, color = PhupColors.OnWineMuted)
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(listPadding(top = 14))) {
            Setting(PhupIcons.Shield, "Privacidade", "Visto por último, foto, bloqueados")
            Setting(PhupIcons.Bell, "Notificações", "Som, vibração e tela bloqueada") { Notifier.openSettings(context) }
            Setting(PhupIcons.Sun, "Aparência", "Cores, papel de parede, tema escuro")
            Setting(PhupIcons.Storage, "Armazenamento", "Fotos, vídeos e backups")
            Setting(PhupIcons.Devices, "Aparelhos conectados", "Computador e tablet")
            Setting(PhupIcons.Help, "Ajuda", "Dúvidas e contato")
            Setting(PhupIcons.Plus, "Convidar amigos", "Mande o link do Phup")
            if (onLogout != null) Setting(PhupIcons.Exit, "Sair", "Apaga as conversas deste aparelho") { leaving = true }
        }
    }
    if (leaving && onLogout != null) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Sair do Phup?", style = MaterialTheme.typography.titleLarge) },
            text = { Text("Suas conversas ficam só neste aparelho e serão apagadas. Não dá para recuperar depois.") },
            confirmButton = { TextButton(onLogout) { Text("Sair e apagar", color = PhupColors.Missed) } },
            dismissButton = { TextButton({ leaving = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Setting(icon: ImageVector, title: String, detail: String, onClick: (() -> Unit)? = null) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable { onClick?.invoke() ?: context.notReady() }.padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(16.dp)).background(PhupColors.Blush),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = PhupColors.Wine)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
        }
        Icon(PhupIcons.Chevron, contentDescription = null, tint = Color(0xFF8A707B), modifier = Modifier.size(18.dp))
    }
}
