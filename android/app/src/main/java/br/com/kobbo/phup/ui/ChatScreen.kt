package br.com.kobbo.phup.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.Message
import br.com.kobbo.phup.data.Reply
import br.com.kobbo.phup.data.summary
import br.com.kobbo.phup.push.Notifier

/** O mesmo limite do servidor. */
private const val MAX_TEXT = 4_000

private val HeaderShape = RoundedCornerShape(bottomStart = 26.dp, bottomEnd = 26.dp)
private val MineShape = RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp)
private val TheirShape = RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp)

@Composable
fun ChatScreen(repository: ChatRepository, chatId: String, onBack: () -> Unit, onCall: (String) -> Unit) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val typing by repository.typing.collectAsStateWithLifecycle()
    val chat = chats.find { it.contact.id == chatId } ?: return
    val backdrop = rememberBackdrop()
    val listState = rememberLazyListState()
    val context = LocalContext.current
    var composerHeight by remember { mutableIntStateOf(0) }
    val messages = remember(chat.messages) { chat.messages.asReversed() }

    // Enquanto a conversa está aberta, tudo o que chega já conta como lido.
    LaunchedEffect(chat.messages.lastOrNull()?.id) {
        repository.markRead(chatId)
        Notifier.cancel(context, chatId)
        listState.animateScrollToItem(0)
    }

    var showingCode by rememberSaveable { mutableStateOf(false) }
    val onSecurity = { showingCode = true }.takeIf { !repository.demo }
    if (showingCode) {
        SecurityDialog(chat.contact.name, remember(chat.messages.size) { repository.securityCode(chatId) }) { showingCode = false }
    }

    Box(Modifier.fillMaxSize().background(PhupColors.ChatBackground).imePadding()) {
        Box(Modifier.fillMaxSize().backdropSource(backdrop).background(PhupColors.ChatBackground)) {
            Column {
                ChatHeader(chat.contact, chatId in typing, onBack, onCall, onSecurity)
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 16.dp,
                        bottom = with(LocalDensity.current) { composerHeight.toDp() } + 8.dp,
                    ),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(messages, key = { _, it -> it.id }) { index, message ->
                        Column(Modifier.animateItem()) {
                            // A lista está invertida: o próximo item é a mensagem anterior.
                            if (messages.getOrNull(index + 1)?.day != message.day) DayChip(message.day)
                            val content = message.content
                            if (content is Content.Notice) SystemNote(content.text, onSecurity) else Bubble(message)
                        }
                    }
                    if (!repository.demo) {
                        item(key = "criptografia") {
                            SystemNote(
                                "As mensagens são criptografadas de ponta a ponta. Só você e ${chat.contact.name} conseguem ler.",
                                onSecurity,
                            )
                        }
                    }
                }
            }
        }
        Composer(
            backdrop = backdrop,
            onType = { repository.onTyping(chatId) },
            onSend = { repository.send(chatId, it) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { composerHeight = it.height },
        )
    }
}

@Composable
private fun ChatHeader(contact: Contact, typing: Boolean, onBack: () -> Unit, onCall: (String) -> Unit, onSecurity: (() -> Unit)?) {
    val status = when {
        typing -> "digitando…"
        contact.isGroup -> "grupo"
        contact.username != null -> "@${contact.username}"
        else -> "online agora"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(HeaderShape)
            .background(PhupColors.Wine)
            .statusBarsPadding()
            .padding(start = 6.dp, end = 10.dp, top = 8.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(PhupIcons.Back, "Voltar", onBack)
        Avatar(contact, 44.dp)
        Column(
            Modifier
                .weight(1f)
                .clickable(enabled = onSecurity != null, onClickLabel = "Ver código de segurança") { onSecurity?.invoke() }
                .padding(start = 12.dp),
        ) {
            Text(
                contact.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(status, style = MaterialTheme.typography.bodyMedium, color = PhupColors.OnWineMuted)
        }
        RoundButton(PhupIcons.Video, "Chamada de vídeo", { onCall(contact.id) })
        RoundButton(PhupIcons.Phone, "Chamada de voz", { onCall(contact.id) })
    }
}

/** Aviso do próprio app no meio da conversa. */
@Composable
private fun SystemNote(text: String, onClick: (() -> Unit)?) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = PhupColors.Wine,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(PhupColors.DayChip)
                .clickable(enabled = onClick != null) { onClick?.invoke() }
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun SecurityDialog(name: String, code: String?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Código de segurança", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (code == null) {
                    Text("O código aparece depois da primeira mensagem.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(
                        code.split(' ').chunked(4).joinToString("\n") { it.joinToString("  ") },
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum", lineHeight = 30.sp),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Compare com o que aparece no aparelho de $name, pessoalmente ou em uma ligação. " +
                            "Se os números forem iguais, ninguém está no meio da conversa.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Fechar") } },
    )
}

@Composable
private fun DayChip(day: String) {
    Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
        Text(
            day,
            style = MaterialTheme.typography.labelMedium,
            color = PhupColors.Wine,
            modifier = Modifier.clip(CircleShape).background(PhupColors.DayChip).padding(horizontal = 14.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun Bubble(message: Message, modifier: Modifier = Modifier) {
    val mine = message.mine
    val content = message.content
    Box(modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier
                .widthIn(max = 280.dp)
                .clip(if (mine) MineShape else TheirShape)
                .background(if (mine) PhupColors.Mine else Color.White)
                .padding(if (content is Content.Photo) PaddingValues(5.dp) else PaddingValues(14.dp, 10.dp, 14.dp, 8.dp)),
        ) {
            message.author?.let {
                Text(it, style = MaterialTheme.typography.labelLarge, color = PhupColors.Magenta)
            }
            message.replyTo?.let { Quote(it) }
            when (content) {
                is Content.Text -> Text(
                    content.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (mine) Color.White else PhupColors.Ink,
                )
                is Content.Unreadable -> Text(
                    content.summary(),
                    style = MaterialTheme.typography.bodyLarge,
                    fontStyle = FontStyle.Italic,
                    color = PhupColors.Muted,
                )
                is Content.Notice -> Unit // aparece fora do balão
                is Content.Audio -> AudioPlayer(content.duration, mine)
                is Content.Photo -> Photo(content)
            }
            Row(
                Modifier.align(Alignment.End).padding(top = 2.dp, end = if (content is Content.Photo) 8.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    message.time,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Normal,
                    color = if (mine) PhupColors.OnWineMuted else PhupColors.Muted,
                )
                if (mine) Ticks(message.delivery, read = PhupColors.MangoSoft, delivered = PhupColors.OnWineMuted)
            }
        }
    }
}

@Composable
private fun Quote(reply: Reply) {
    Column(
        Modifier
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(PhupColors.MineQuote)
            .padding(horizontal = 11.dp, vertical = 7.dp),
    ) {
        Text(reply.author, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PhupColors.MangoSoft)
        Text(reply.text, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Blush)
    }
}

@Composable
private fun Photo(photo: Content.Photo) {
    Image(
        painterResource(photo.image),
        contentDescription = photo.caption.ifBlank { "Foto" },
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(width = 236.dp, height = 170.dp).clip(RoundedCornerShape(17.dp)),
    )
    if (photo.caption.isNotBlank()) {
        Text(photo.caption, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 9.dp, top = 7.dp))
    }
}

private val Waveform = listOf(8, 14, 22, 12, 18, 26, 16, 10, 20, 28, 18, 12, 16, 22, 14, 8, 18, 12, 20, 10, 6)

/** Ainda não há áudio de verdade: o botão só alterna o estado. */
@Composable
private fun AudioPlayer(duration: String, mine: Boolean) {
    var playing by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(
            icon = if (playing) PhupIcons.Pause else PhupIcons.Play,
            label = if (playing) "Pausar áudio" else "Ouvir áudio",
            onClick = { playing = !playing },
            background = PhupColors.Mango,
            tint = PhupColors.Ink,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Waveform.forEach {
                Box(
                    Modifier
                        .size(width = 3.dp, height = it.dp)
                        .clip(CircleShape)
                        .background(if (mine) PhupColors.MangoSoft else PhupColors.Magenta),
                )
            }
        }
        Text(
            duration,
            style = MaterialTheme.typography.labelMedium,
            color = if (mine) PhupColors.OnWineMuted else PhupColors.Muted,
        )
    }
}

@Composable
private fun Composer(backdrop: Backdrop, onType: () -> Unit, onSend: (String) -> Unit, modifier: Modifier = Modifier) {
    var draft by rememberSaveable { mutableStateOf("") }
    val canSend = draft.isNotBlank()
    val context = LocalContext.current

    Row(
        modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        BasicTextField(
            value = draft,
            onValueChange = {
                if (it.isNotBlank() && it != draft) onType()
                draft = it.take(MAX_TEXT)
            },
            maxLines = 5,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = PhupColors.Ink),
            cursorBrush = SolidColor(PhupColors.Wine),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.weight(1f),
        ) { field ->
            Row(
                Modifier
                    .heightIn(min = 58.dp)
                    .liquidGlass(backdrop, cornerRadius = 29.dp, tint = Color.White.copy(alpha = 0.55f))
                    .padding(start = 5.dp, end = 18.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundButton(PhupIcons.Plus, "Anexar", { context.notReady() }, tint = PhupColors.Wine)
                Box(Modifier.weight(1f)) {
                    if (draft.isEmpty()) {
                        Text("Mensagem", style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
                    }
                    field()
                }
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(58.dp)
                .liquidGlass(
                    backdrop,
                    cornerRadius = 29.dp,
                    tint = PhupColors.Mango.copy(alpha = 0.85f),
                    glow = Color(0xFFD66E00).copy(alpha = 0.22f),
                    shadow = Color(0xFF8A4B00),
                )
                .clip(CircleShape)
                .clickable(role = Role.Button) {
                    if (canSend) {
                        onSend(draft)
                        draft = ""
                    } else {
                        context.notReady()
                    }
                },
        ) {
            Icon(
                if (canSend) PhupIcons.Send else PhupIcons.Mic,
                contentDescription = if (canSend) "Enviar" else "Gravar áudio",
                tint = PhupColors.Ink,
            )
        }
    }
}
