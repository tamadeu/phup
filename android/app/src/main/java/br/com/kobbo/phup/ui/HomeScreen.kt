package br.com.kobbo.phup.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.Delivery
import br.com.kobbo.phup.data.Moment
import br.com.kobbo.phup.data.Profile
import br.com.kobbo.phup.push.Notifier

@Composable
fun HomeScreen(
    repository: ChatRepository,
    onOpenChat: (String) -> Unit,
    onCall: (String) -> Unit,
    scheme: Scheme,
    onAppearance: () -> Unit,
    onBackup: () -> Unit,
    onNewGroup: () -> Unit,
    onLogout: (() -> Unit)?,
    onOpenMoment: (Int) -> Unit,
) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val me by repository.me.collectAsStateWithLifecycle()
    var optionsFor by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf(Tab.Chats) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val backdrop = rememberBackdrop()

    BackHandler(enabled = tab != Tab.Chats) { tab = Tab.Chats }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
            when (tab) {
                Tab.Chats -> ChatsTab(chats, onOpenChat, onOptions = { id: String -> optionsFor = id }.takeIf { !repository.demo })
                Tab.Moments -> MomentsTab(me, repository.moments, onOpenMoment)
                Tab.Calls -> CallsTab(repository.calls, onCall)
                Tab.You -> YouTab(me, scheme, onAppearance, repository, onBackup, onLogout, onPhoto = repository::setMyPhoto.takeIf { !repository.demo })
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

    chats.find { it.contact.id == optionsFor }?.let { chat ->
        ChatOptions(chat, onDismiss = { optionsFor = null }) { repository.clearChat(chat.contact.id) }
    }
    if (picking) {
        ContactPicker(
            title = tab.action,
            contacts = chats.map { it.contact }.filterNot { it.isSelf }.sortedBy { it.name },
            self = if (tab == Tab.Chats && !repository.demo) me else null,
            onSelf = {
                picking = false
                onOpenChat(repository.openSelfChat())
            },
            onNewGroup = {
                picking = false
                onNewGroup()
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
    bottom = 78.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
)

/** Uma linha de lista dentro de um cartão, sem perder a rolagem eficiente. */
@Composable
private fun CardRow(index: Int, count: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val first = index == 0
    val last = index == count - 1
    val shape = RoundedCornerShape(
        topStart = if (first) 20.dp else 0.dp,
        topEnd = if (first) 20.dp else 0.dp,
        bottomStart = if (last) 20.dp else 0.dp,
        bottomEnd = if (last) 20.dp else 0.dp,
    )
    Box(
        modifier
            .padding(start = 12.dp, end = 12.dp, bottom = if (last) 12.dp else 0.dp)
            .clip(shape)
            .background(Color.White)
            .padding(top = if (first) 4.dp else 0.dp, bottom = if (last) 4.dp else 0.dp),
    ) { content() }
}

// Conversas

@Composable
private fun ChatsTab(chats: List<Chat>, onOpenChat: (String) -> Unit, onOptions: ((String) -> Unit)?) {
    var query by rememberSaveable { mutableStateOf("") }
    val visible = chats.filter { it.contact.name.contains(query.trim(), ignoreCase = true) }
    val (unread, others) = visible.partition { it.unread > 0 }
    val sections = listOf("Não lidas" to unread, "Recentes" to others).filter { it.second.isNotEmpty() }
    val context = LocalContext.current

    TabPage(
        header = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PageTitle("Phup")
                    RoundButton(PhupIcons.Camera, "Abrir câmera", { context.notReady() }, background = PhupColors.Field)
                }
                SearchField(query) { query = it }
            }
        },
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding()) {
            for ((title, list) in sections) {
                // Sem nada por ler, um título só repetiria o óbvio.
                if (unread.isNotEmpty()) {
                    item(key = title) { SectionTitle(title, Modifier.animateItem().padding(start = 12.dp, end = 12.dp, top = 4.dp)) }
                }
                items(list, key = { it.contact.id }) { chat ->
                    Box(
                        Modifier
                            .animateItem()
                            .padding(start = 12.dp, end = 12.dp, bottom = 6.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(PhupColors.Card),
                    ) {
                        ChatRow(chat, onOptions?.let { { it(chat.contact.id) } }) { onOpenChat(chat.contact.id) }
                    }
                }
            }
            if (visible.isEmpty()) {
                item {
                    EmptyText(
                        if (chats.isEmpty()) {
                            "Suas conversas aparecem aqui. Toque em + e escreva o usuário de alguém."
                        } else {
                            "Nenhuma conversa com esse nome."
                        },
                    )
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
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = if (PhupColors.DarkHeader) Color.White else PhupColors.Ink),
        cursorBrush = SolidColor(PhupColors.HeaderIcon),
        modifier = Modifier.fillMaxWidth(),
    ) { field ->
        Row(
            Modifier.heightIn(min = 40.dp).clip(CircleShape).background(PhupColors.Field).padding(horizontal = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PhupIcons.Search, contentDescription = null, tint = PhupColors.OnHeaderMuted, modifier = Modifier.size(18.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text("Buscar pessoas e grupos", style = MaterialTheme.typography.bodyLarge, color = PhupColors.OnHeaderMuted)
                }
                field()
            }
        }
    }
}

private fun clearLabel(chat: Chat) = when {
    chat.group?.left == false -> "Limpar mensagens"
    chat.group != null -> "Apagar grupo"
    else -> "Apagar conversa"
}

@Composable
fun ClearChatDialog(chat: Chat, onDismiss: () -> Unit, onClear: () -> Unit) {
    val inGroup = chat.group?.left == false
    ConfirmDialog(
        title = "${clearLabel(chat)}?",
        text = "As mensagens, fotos e áudios somem deste aparelho, e não dá para recuperar." +
            when {
                chat.contact.isSelf -> ""
                inGroup -> " Você continua no grupo, e as outras pessoas ficam com as cópias delas."
                chat.group != null -> " As outras pessoas ficam com as cópias delas."
                else -> " A outra pessoa fica com a cópia dela."
            },
        action = if (inGroup) "Limpar" else "Apagar",
        onDismiss = onDismiss,
    ) { onClear() }
}

/** Aparece ao segurar uma conversa da lista. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatOptions(chat: Chat, onDismiss: () -> Unit, onClear: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    if (confirming) {
        ClearChatDialog(chat, onDismiss, onClear)
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Text(
            chat.contact.name,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            ActionRow(PhupIcons.Trash, clearLabel(chat), danger = true) { confirming = true }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(chat: Chat, onOptions: (() -> Unit)?, onClick: () -> Unit) {
    val last = chat.messages.lastOrNull()
    val unread = chat.unread > 0
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onLongClickLabel = "Opções", onLongClick = onOptions, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(chat.contact, 42.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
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
                    color = if (unread) PhupColors.Accent else PhupColors.Muted,
                )
            }
            Row(
                Modifier.heightIn(min = 19.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (last?.mine == true && last.content !is Content.Erased && !chat.contact.isSelf) {
                    Ticks(last.delivery, read = PhupColors.Accent, delivered = PhupColors.Muted)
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
        modifier = Modifier.size(16.dp),
    )
}

@Composable
private fun UnreadBadge(count: Int) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 19.dp)
            .widthIn(min = 19.dp)
            .clip(CircleShape)
            .background(PhupColors.Badge)
            .padding(horizontal = 6.dp),
    ) {
        Text("$count", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PhupColors.OnBadge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactPicker(
    title: String,
    contacts: List<Contact>,
    self: Profile?,
    onSelf: () -> Unit,
    onNewGroup: () -> Unit,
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
                item(key = "grupo") {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onNewGroup).padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(PhupColors.Soft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(PhupIcons.People, contentDescription = null, tint = PhupColors.Accent, modifier = Modifier.size(22.dp))
                        }
                        Column {
                            Text("Novo grupo", style = MaterialTheme.typography.titleMedium)
                            Text("Até 50 pessoas", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
                        }
                    }
                }
                item(key = "você") {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onSelf).padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MyAvatar(self, 42)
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
                    Avatar(contact, 42.dp)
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
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(listPadding())) {
            Row(
                Modifier
                    .padding(horizontal = 12.dp)
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(Color.White)
                    .clickable { context.notReady() }
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MyAvatar(me, 42)
                Column {
                    Text("Seu momento", style = MaterialTheme.typography.titleMedium)
                    Text("Some em 24 horas", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
                }
            }
            if (moments.isEmpty()) {
                EmptyText("Os momentos dos seus contatos vão aparecer aqui em uma próxima versão.")
                return@Column
            }
            SectionTitle("Novidades", Modifier.padding(start = 12.dp, top = 12.dp))
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(2) { column ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            .clip(CardShape)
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
            Avatar(moment.contact, 28.dp)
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
        Modifier.fillMaxSize().background(PhupColors.Ink).clickable(onClickLabel = "Fechar", onClick = onClose),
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
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding()) {
            if (calls.isEmpty()) item { EmptyText("As chamadas chegam em uma próxima versão.") }
            itemsIndexed(calls) { index, call ->
                val missed = call.direction == CallDirection.Missed
                val kind = if (call.video) "Vídeo" else call.direction.label
                CardRow(index, calls.size) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(call.contact, 42.dp)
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
                            background = PhupColors.Soft,
                            tint = PhupColors.Accent,
                        )
                    }
                }
            }
        }
    }
}

// Você

@Composable
private fun MyAvatar(me: Profile, size: Int) = Avatar(Contact("eu", me.name, me.avatar, photo = me.photo), size.dp)

@Composable
private fun EmptyText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = PhupColors.OnHeaderMuted,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 32.dp),
    )
}

@Composable
private fun YouTab(
    me: Profile,
    scheme: Scheme,
    onAppearance: () -> Unit,
    repository: ChatRepository,
    onBackup: () -> Unit,
    onLogout: (() -> Unit)?,
    onPhoto: ((ByteArray?) -> Unit)?,
) {
    var changingPhoto by rememberSaveable { mutableStateOf(false) }
    if (onPhoto != null) PortraitSheet(changingPhoto, me.photo != null, onDismiss = { changingPhoto = false }, onPhoto)
    val backup by repository.backup.collectAsStateWithLifecycle()
    var leaving by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    TabPage(
        header = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(CircleShape).clickable(enabled = onPhoto != null, onClickLabel = "Mudar a foto") { changingPhoto = true }) {
                    MyAvatar(me, 60)
                }
                Column {
                    PageTitle(me.name)
                    Text(me.username?.let { "@$it" } ?: "Escrevendo, respondo logo", style = MaterialTheme.typography.bodyLarge, color = PhupColors.OnHeaderMuted)
                }
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(listPadding()).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.clip(CardShape).background(Color.White).padding(vertical = 4.dp)) {
                if (onPhoto != null) Setting(PhupIcons.Camera, "Foto de perfil") { changingPhoto = true }
                Setting(PhupIcons.Palette, "Aparência", scheme.label, onAppearance)
                if (!repository.demo) Setting(PhupIcons.Storage, "Backup", if (backup.enabled) "Ligado" else "Desligado", onBackup)
                Setting(PhupIcons.Bell, "Notificações") { Notifier.openSettings(context) }
                Setting(PhupIcons.Shield, "Privacidade")
                Setting(PhupIcons.Devices, "Aparelhos conectados")
            }
            Column(Modifier.clip(CardShape).background(Color.White).padding(vertical = 4.dp)) {
                Setting(PhupIcons.Help, "Ajuda")
                Setting(PhupIcons.Plus, "Convidar amigos")
                if (onLogout != null) Setting(PhupIcons.Exit, "Sair") { leaving = true }
            }
        }
    }
    if (leaving && onLogout != null) {
        LogoutDialog(backup.enabled, repository::backupNow, onDismiss = { leaving = false }, onLogout)
    }
}

@Composable
private fun LogoutDialog(hasBackup: Boolean, backupNow: suspend () -> Unit, onDismiss: () -> Unit, onLogout: () -> Unit) {
    val request = rememberRequest()
    val failed = request.error != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sair do Phup?", style = MaterialTheme.typography.titleLarge) },
        text = {
            Text(
                when {
                    failed -> "Não deu para atualizar o backup: ${request.error} Se sair assim, você perde o que chegou depois da última cópia."
                    hasBackup -> "As conversas serão apagadas deste aparelho. Antes, o Phup atualiza o backup, e você pode restaurar as mensagens de texto ao entrar de novo."
                    else -> "Suas conversas ficam só neste aparelho e serão apagadas. Não dá para recuperar depois. Para guardá-las, ligue o backup antes de sair."
                },
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!hasBackup || failed) {
                        onLogout()
                    } else {
                        request.run {
                            backupNow()
                            onLogout()
                        }
                    }
                },
                enabled = !request.busy,
            ) { Text(if (failed) "Sair mesmo assim" else "Sair e apagar", color = PhupColors.Missed) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun Setting(icon: ImageVector, title: String, value: String = "", onClick: (() -> Unit)? = null) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick?.invoke() ?: context.notReady() }
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = PhupColors.Accent, modifier = Modifier.size(20.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
        Icon(PhupIcons.Chevron, contentDescription = null, tint = PhupColors.Muted, modifier = Modifier.size(15.dp))
    }
}
