package br.com.kobbo.phup.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.Chat
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.MediaFile
import br.com.kobbo.phup.data.Message
import br.com.kobbo.phup.data.sharedLinks
import br.com.kobbo.phup.media.openFile
import br.com.kobbo.phup.media.rememberPhoto

private const val COLUMNS = 3
private const val FIRST_PHOTOS = 2 * COLUMNS

private enum class Shelf(val label: String, val empty: String) {
    Photos("Fotos", "Nenhuma foto nesta conversa ainda."),
    Audios("Áudios", "Nenhum áudio nesta conversa ainda."),
    Links("Links", "Nenhum link nesta conversa ainda."),
    Files("Arquivos", "Nenhum arquivo nesta conversa ainda."),
    Groups("Grupos", "Vocês não têm grupos em comum."),
}

/** O perfil da pessoa, aberto pelo topo da conversa. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactScreen(
    repository: ChatRepository,
    chatId: String,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    onCall: (video: Boolean) -> Unit,
    onAlerts: () -> Unit,
    onClear: () -> Unit,
) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val chat = chats.find { it.contact.id == chatId } ?: return
    val contact = chat.contact
    var showingCode by rememberSaveable { mutableStateOf(false) }
    var showingOptions by rememberSaveable { mutableStateOf(false) }
    var clearing by rememberSaveable { mutableStateOf(false) }
    var blocking by rememberSaveable { mutableStateOf(false) }
    var reporting by rememberSaveable { mutableStateOf(false) }
    var unlinking by rememberSaveable { mutableStateOf(false) }
    val link = rememberLinkContact { repository.linkPhoneContact(chatId, it) }
    val context = LocalContext.current
    var viewing by remember { mutableStateOf<Pair<String, String>?>(null) }
    val inCommon = if (contact.username == null) {
        emptyList()
    } else {
        chats.filter { other -> other.group?.let { !it.left && it.members.any { m -> m.username == contact.username } } == true }
    }
    // A chave da pessoa pode chegar ou mudar com uma mensagem.
    val code = remember(chatId, chat.messages.size) { repository.securityCode(chatId) }
    val seal = remember(code) { sealOf(code) }
    var shelf by rememberSaveable { mutableStateOf(Shelf.Photos) }
    val shelves = if (contact.isSelf) Shelf.entries - Shelf.Groups else Shelf.entries
    val photos = remember(chat.messages) { sharedPhotos(chat) }
    val audios = remember(chat.messages) { chat.messages.asReversed().filter { (it.content as? Content.Audio)?.file is MediaFile.Ready } }
    val files = remember(chat.messages) { chat.messages.asReversed().filter { it.content is Content.File && it.content.file != MediaFile.Gone } }
    val links = remember(chat.messages) { chat.sharedLinks() }
    val playback = rememberPlayback()
    if (seal != null) LightStatusBarIcons()
    val list = rememberLazyListState()
    val passedCover by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    val bar by animateFloatAsState(if (passedCover) 1f else 0f, label = "topo")

    Box(Modifier.fillMaxSize().background(Color.White)) {
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp,
            ),
        ) {
            item {
                Cover(contact, seal, onCall) { contact.photo?.let { viewing = it to "" } }
            }
            item {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
                    Text(contact.name, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 32.sp, lineHeight = 35.sp), color = PhupColors.OnNote)
                    if (contact.isSelf) {
                        Text("Seus recados", style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
                    } else {
                        contact.username?.let {
                            // Com o nome da agenda no lugar, o que a pessoa escolheu continua à vista: é ele que os outros conhecem.
                            val own = contact.ownName.takeIf { name -> contact.phone != null && name != contact.name }
                            Text(listOfNotNull(own, "@$it").joinToString(" · "), style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
                        }
                    }
                    if (contact.blocked) Text("Você bloqueou esta pessoa", style = MaterialTheme.typography.titleSmall, color = PhupColors.Missed, modifier = Modifier.padding(top = 6.dp))
                    if (seal != null) SealCard(contact.name.substringBefore(' ')) { showingCode = true }
                }
            }
            item { ShelfTabs(shelves, shelf) { shelf = it } }
            when (shelf) {
                Shelf.Photos -> {
                    if (photos.isEmpty()) item { EmptyShelf(shelf) }
                    items(photos.chunked(3).withIndex().toList()) { (index, group) ->
                        PhotoGroup(group, mirrored = index % 2 == 1) { path, caption -> viewing = path to caption }
                    }
                }
                Shelf.Audios -> {
                    if (audios.isEmpty()) item { EmptyShelf(shelf) }
                    items(audios, key = { it.id }) { message ->
                        ShelfRow(message, contact) { AudioContent(message.content as Content.Audio, mine = false, playback) }
                    }
                }
                Shelf.Links -> {
                    if (links.isEmpty()) item { EmptyShelf(shelf) }
                    items(links) { link ->
                        SharedLinkRow(link, if (contact.isSelf) null else if (link.message.mine) "Você" else contact.name.substringBefore(' '))
                    }
                }
                Shelf.Files -> {
                    if (files.isEmpty()) item { EmptyShelf(shelf) }
                    items(files, key = { it.id }) { message ->
                        val content = message.content as Content.File
                        ShelfRow(message, contact) {
                            FileContent(content, mine = false, onOptions = null) {
                                val file = content.file
                                if (file is MediaFile.Ready) openFile(context, file.path, content.name) else repository.download(chatId, message.id)
                            }
                        }
                    }
                }
                Shelf.Groups -> {
                    if (inCommon.isEmpty()) item { EmptyShelf(shelf) }
                    items(inCommon, key = { it.contact.id }) { group -> GroupRow(group) { onOpenChat(group.contact.id) } }
                }
            }
        }
        // Ao rolar, nada passa por baixo da hora e da bateria.
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(if (seal != null) SealDark else PhupColors.Header))
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .drawBehind { drawRect(Color.White, alpha = bar) }
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FloatingButton(PhupIcons.Back, "Voltar", onBack)
            Box(Modifier.weight(1f)) {
                if (passedCover) {
                    Text(
                        contact.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = PhupColors.OnNote,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer { alpha = bar },
                    )
                }
            }
            FloatingButton(PhupIcons.More, "Mais opções") { showingOptions = true }
        }
        viewing?.let { (path, caption) -> PhotoViewer(path, caption) { viewing = null } }
    }
    if (showingOptions) {
        ModalBottomSheet(onDismissRequest = { showingOptions = false }, containerColor = Color.White) {
            fun then(action: () -> Unit): () -> Unit = {
                showingOptions = false
                action()
            }
            Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
                if (!contact.isSelf) {
                    ActionRow(
                        if (chat.favorite) PhupIcons.StarFilled else PhupIcons.Star,
                        if (chat.favorite) "Tirar dos favoritos" else "Favoritar",
                        onClick = then { repository.setFavorite(chatId, !chat.favorite) },
                    )
                    ActionRow(PhupIcons.Bell, "Notificações", onClick = then(onAlerts))
                }
                if (!contact.isSelf && !repository.demo) {
                    val phone = contact.phone
                    if (phone == null) {
                        ActionRow(PhupIcons.Person, "Vincular a um contato do celular", onClick = then(link))
                    } else {
                        ActionRow(PhupIcons.Person, "Ver nos contatos do celular", onClick = then { openPhoneContact(context, phone) })
                        ActionRow(PhupIcons.Pencil, "Trocar o contato", onClick = then(link))
                        ActionRow(PhupIcons.Close, "Desvincular", onClick = then { unlinking = true })
                    }
                }
                if (!contact.isSelf && !contact.gone) ActionRow(PhupIcons.Shield, "Código de segurança", onClick = then { showingCode = true })
                ActionRow(PhupIcons.Trash, "Apagar conversa", danger = true, onClick = then { clearing = true })
                if (!contact.isSelf) {
                    if (!contact.gone) {
                        ActionRow(PhupIcons.Close, if (contact.blocked) "Desbloquear" else "Bloquear", danger = !contact.blocked, onClick = then { blocking = true })
                    }
                    ActionRow(PhupIcons.Alert, "Denunciar", danger = true, onClick = then { reporting = true })
                }
            }
        }
    }
    if (showingCode) SecurityDialog(contact.name, code) { showingCode = false }
    if (unlinking) {
        ConfirmDialog(
            title = "Desvincular?",
            text = "O Phup volta a mostrar ${contact.ownName ?: "@${contact.username}"}. O contato do celular não muda.",
            action = "Desvincular",
            onDismiss = { unlinking = false },
        ) {
            repository.linkPhoneContact(chatId, null)
            unlinking = false
        }
    }
    if (blocking) BlockDialog(contact, repository) { blocking = false }
    if (reporting) {
        ReportSheet(repository, chatId, contact.name, canBlock = contact.reachable) { reporting = false }
    }
    if (clearing) ClearChatDialog(chat, onDismiss = { clearing = false }, onClear)
}

/** O selo da conversa, com a foto por cima da borda. Sem o código, fica só a cor. */
@Composable
private fun Cover(contact: Contact, seal: List<SealTile>?, onCall: (video: Boolean) -> Unit, onPhoto: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().background(if (seal != null) SealDark else PhupColors.Header), contentAlignment = Alignment.Center) {
                // Deitado, o desenho não toma a tela inteira.
                if (seal != null) Seal(seal, Modifier.widthIn(max = 480.dp).fillMaxWidth()) else Box(Modifier.height(128.dp))
            }
            Spacer(Modifier.height(62.dp))
        }
        Row(
            Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(start = 15.dp, end = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.background(Color.White, PortraitFrame).padding(5.dp)) {
                Avatar(contact, 104.dp, if (contact.photo != null) Modifier.clickable(onClickLabel = "Ver foto", onClick = onPhoto) else Modifier, PortraitShape)
            }
            Spacer(Modifier.weight(1f))
            if (!contact.isSelf && contact.reachable) {
                RoundButton(PhupIcons.Phone, "Chamada de voz", { onCall(false) }, Modifier.padding(bottom = 5.dp), 50.dp, PhupColors.Action, PhupColors.OnAction)
                RoundButton(PhupIcons.Video, "Chamada de vídeo", { onCall(true) }, Modifier.padding(bottom = 5.dp), 50.dp, PhupColors.Action, PhupColors.OnAction)
            }
        }
    }
}

/** O recorte de um balão de conversa. */
private val PortraitShape = RoundedCornerShape(34.dp, 34.dp, 34.dp, 8.dp)
private val PortraitFrame = RoundedCornerShape(39.dp, 39.dp, 39.dp, 13.dp)

@Composable
private fun SealCard(name: String, onCompare: () -> Unit) {
    Column(
        Modifier
            .padding(top = 14.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp))
            .background(PhupColors.Soft)
            .padding(top = 13.dp, bottom = 3.dp),
    ) {
        Text(
            "O desenho lá em cima é só desta conversa. Se o do celular de $name for igual, ninguém está no meio dela.",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Row(
            Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onCompare).heightIn(min = 48.dp).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PhupIcons.Shield, contentDescription = null, tint = PhupColors.Accent, modifier = Modifier.size(20.dp))
            Text("Comparar", style = MaterialTheme.typography.titleMedium, color = PhupColors.Accent)
        }
    }
}

@Composable
private fun FloatingButton(icon: ImageVector, label: String, onClick: () -> Unit) =
    RoundButton(icon, label, onClick, Modifier.shadow(6.dp, CircleShape), 44.dp, Color.White.copy(alpha = 0.92f), PhupColors.Accent)

@Composable
private fun ShelfTabs(shelves: List<Shelf>, selected: Shelf, onSelect: (Shelf) -> Unit) {
    Column(Modifier.padding(top = 8.dp, bottom = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(26.dp),
        ) {
            shelves.forEach { shelf ->
                val on = shelf == selected
                val line = if (on) PhupColors.Badge else Color.Transparent
                Box(
                    Modifier
                        .selectable(on, role = Role.Tab) { onSelect(shelf) }
                        .height(48.dp)
                        .drawBehind { drawRoundRect(line, Offset(0f, size.height - 3.dp.toPx()), Size(size.width, 3.dp.toPx()), CornerRadius(2.dp.toPx())) }
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(shelf.label, style = MaterialTheme.typography.titleMedium, color = if (on) PhupColors.OnNote else PhupColors.Muted)
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(PhupColors.Note))
    }
}

@Composable
private fun EmptyShelf(shelf: Shelf) =
    Text(shelf.empty, style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))

/** Um item da conversa, com quem mandou e quando. */
@Composable
private fun ShelfRow(message: Message, contact: Contact, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        Text(
            if (contact.isSelf) message.day else "${if (message.mine) "Você" else contact.name.substringBefore(' ')}\n${message.day}",
            style = MaterialTheme.typography.bodyMedium,
            color = PhupColors.Muted,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Três fotos: uma alta e duas empilhadas, alternando o lado. As que sobram dividem a linha. */
@Composable
private fun PhotoGroup(photos: List<Pair<String, String>>, mirrored: Boolean, onOpen: (path: String, caption: String) -> Unit) {
    val row = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp)
    @Composable
    fun Photo(photo: Pair<String, String>, modifier: Modifier) = Thumbnail(photo.first, photo.second, modifier, 22.dp) { onOpen(photo.first, photo.second) }
    if (photos.size < 3) {
        Row(row, horizontalArrangement = Arrangement.spacedBy(8.dp)) { photos.forEach { Photo(it, Modifier.weight(1f).aspectRatio(if (photos.size == 1) 1.8f else 1f)) } }
        return
    }
    Row(row.height(196.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val tall = Modifier.weight(1f).fillMaxHeight()
        if (!mirrored) Photo(photos[0], tall)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (photo in photos.drop(1)) Photo(photo, Modifier.weight(1f).fillMaxWidth())
        }
        if (mirrored) Photo(photos[0], tall)
    }
}

@Composable
private fun GroupRow(group: Chat, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(group.contact, 42.dp)
        Column(Modifier.weight(1f)) {
            Text(group.contact.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                group.group!!.members.joinToString { if (it.isMe) "você" else it.name.substringBefore(' ') },
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Fotos da conversa que ainda estão neste aparelho, da mais nova para a mais antiga. */
private fun sharedPhotos(chat: Chat): List<Pair<String, String>> = chat.messages.asReversed().mapNotNull { message ->
    val photo = message.content as? Content.Photo
    (photo?.file as? MediaFile.Ready)?.let { it.path to photo.caption }
}

@Composable
fun SharedPhotos(chat: Chat, onOpen: (path: String, caption: String) -> Unit) {
    val photos = remember(chat.messages) { sharedPhotos(chat) }
    var shown by rememberSaveable { mutableIntStateOf(FIRST_PHOTOS) }
    if (photos.isEmpty()) return
    Column {
        SectionTitle(if (photos.size == 1) "1 foto" else "${photos.size} fotos")
        Column(
            Modifier.clip(CardShape).background(PhupColors.Card).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            photos.take(shown).chunked(COLUMNS).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (path, caption) -> Thumbnail(path, caption, Modifier.weight(1f).aspectRatio(1f)) { onOpen(path, caption) } }
                    repeat(COLUMNS - row.size) { Box(Modifier.weight(1f)) }
                }
            }
            if (photos.size > shown) {
                TextButton({ shown += 10 * COLUMNS }, Modifier.align(Alignment.CenterHorizontally)) { Text("Ver mais fotos") }
            }
        }
    }
}

@Composable
private fun Thumbnail(path: String, caption: String, modifier: Modifier, corner: Dp = 12.dp, onClick: () -> Unit) {
    val image by rememberPhoto(path, 400)
    Box(
        modifier
            .clip(RoundedCornerShape(corner))
            .background(PhupColors.Note)
            .clickable(onClickLabel = "Ver foto", onClick = onClick),
    ) {
        image?.let { Image(it, caption.ifBlank { "Foto" }, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
