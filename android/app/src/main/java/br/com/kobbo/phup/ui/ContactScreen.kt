package br.com.kobbo.phup.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.Chat
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.MediaFile
import br.com.kobbo.phup.media.rememberPhoto

private const val COLUMNS = 3
private const val FIRST_PHOTOS = 2 * COLUMNS

/** O perfil da pessoa, aberto pelo topo da conversa. */
@Composable
fun ContactScreen(
    repository: ChatRepository,
    chatId: String,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    onCall: (video: Boolean) -> Unit,
    onClear: () -> Unit,
) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val chat = chats.find { it.contact.id == chatId } ?: return
    val contact = chat.contact
    var showingCode by rememberSaveable { mutableStateOf(false) }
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

    Box(Modifier.fillMaxSize()) {
        GroupPage(if (contact.isSelf) "Seus recados" else "Perfil", onBack) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(
                        contact, 112.dp,
                        contact.photo?.let { path ->
                            Modifier.clickable(onClickLabel = "Ver foto") { viewing = path to "" }
                        } ?: Modifier,
                    )
                    Text(
                        contact.name,
                        style = MaterialTheme.typography.headlineLarge,
                        color = PhupColors.OnHeader,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    contact.username?.let {
                        // Com o nome da agenda no lugar, o que a pessoa escolheu continua à vista: é ele que os outros conhecem.
                        val own = contact.ownName.takeIf { name -> contact.phone != null && name != contact.name }
                        Text(listOfNotNull(own, "@$it").joinToString(" · "), style = MaterialTheme.typography.bodyLarge, color = PhupColors.OnHeaderMuted, textAlign = TextAlign.Center)
                    }
                }
                SharedPhotos(chat) { path, caption -> viewing = path to caption }
                if (inCommon.isNotEmpty()) {
                    Column {
                        SectionTitle(if (inCommon.size == 1) "1 grupo em comum" else "${inCommon.size} grupos em comum")
                        Column(Modifier.clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
                            inCommon.forEach { group -> GroupRow(group) { onOpenChat(group.contact.id) } }
                        }
                    }
                }
                if (!contact.isSelf && !repository.demo) {
                    Column(Modifier.clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
                        val phone = contact.phone
                        if (phone == null) {
                            ActionRow(PhupIcons.Person, "Vincular a um contato do celular", onClick = link)
                        } else {
                            ActionRow(PhupIcons.Person, "Ver nos contatos do celular") { openPhoneContact(context, phone) }
                            ActionRow(PhupIcons.Pencil, "Trocar o contato", onClick = link)
                            ActionRow(PhupIcons.Close, "Desvincular") { unlinking = true }
                        }
                    }
                }
                Column(Modifier.clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
                    if (!contact.isSelf && contact.reachable) {
                        ActionRow(PhupIcons.Phone, "Chamada de voz") { onCall(false) }
                        ActionRow(PhupIcons.Video, "Chamada de vídeo") { onCall(true) }
                    }
                    if (!contact.isSelf && !contact.gone) ActionRow(PhupIcons.Shield, "Código de segurança") { showingCode = true }
                    ActionRow(PhupIcons.Trash, "Apagar conversa", danger = true) { clearing = true }
                }
                if (!contact.isSelf) {
                    Column(Modifier.clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
                        if (!contact.gone) {
                            ActionRow(PhupIcons.Close, if (contact.blocked) "Desbloquear" else "Bloquear", danger = !contact.blocked) { blocking = true }
                        }
                        ActionRow(PhupIcons.Alert, "Denunciar", danger = true) { reporting = true }
                    }
                }
            }
        }
        viewing?.let { (path, caption) -> PhotoViewer(path, caption) { viewing = null } }
    }
    if (showingCode) SecurityDialog(contact.name, repository.securityCode(chatId)) { showingCode = false }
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

@Composable
private fun GroupRow(group: Chat, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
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
@Composable
fun SharedPhotos(chat: Chat, onOpen: (path: String, caption: String) -> Unit) {
    val photos = remember(chat.messages) {
        chat.messages.asReversed().mapNotNull { message ->
            val photo = message.content as? Content.Photo
            (photo?.file as? MediaFile.Ready)?.let { it.path to photo.caption }
        }
    }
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
                    row.forEach { (path, caption) -> Thumbnail(path, caption, Modifier.weight(1f)) { onOpen(path, caption) } }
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
private fun Thumbnail(path: String, caption: String, modifier: Modifier, onClick: () -> Unit) {
    val image by rememberPhoto(path, 400)
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(PhupColors.Note)
            .clickable(onClickLabel = "Ver foto", onClick = onClick),
    ) {
        image?.let { Image(it, caption.ifBlank { "Foto" }, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
