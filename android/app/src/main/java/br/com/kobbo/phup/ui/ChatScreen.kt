package br.com.kobbo.phup.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.call.OngoingCall
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.Delivery
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.FileType
import br.com.kobbo.phup.data.GroupInfo
import br.com.kobbo.phup.data.MediaFile
import br.com.kobbo.phup.data.Message
import br.com.kobbo.phup.data.RemoteGif
import br.com.kobbo.phup.data.Reply
import br.com.kobbo.phup.data.SharedContact
import br.com.kobbo.phup.data.summary
import br.com.kobbo.phup.media.AudioPlayback
import br.com.kobbo.phup.media.AudioRecorder
import br.com.kobbo.phup.media.deleteFile
import br.com.kobbo.phup.media.importPicture
import br.com.kobbo.phup.media.openFile
import br.com.kobbo.phup.media.rememberSaveFile
import br.com.kobbo.phup.media.rememberSavePhoto
import br.com.kobbo.phup.push.Notifier
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** O mesmo limite do servidor. */
private const val MAX_TEXT = 4_000
private const val CLOCK_AFTER = 1_500L

private val HeaderShape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)

@Composable
fun ChatScreen(repository: ChatRepository, chatId: String, onBack: () -> Unit, onCall: (String, Boolean) -> Unit, onMap: (String) -> Unit, ongoing: StateFlow<Map<String, OngoingCall>>, onDetails: () -> Unit) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val typing by repository.typing.collectAsStateWithLifecycle()
    val me by repository.me.collectAsStateWithLifecycle()
    val chat = chats.find { it.contact.id == chatId } ?: return
    val backdrop = rememberBackdrop()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var composerHeight by remember { mutableIntStateOf(0) }
    val messages = remember(chat.messages) { chat.messages.asReversed() }

    // Enquanto a conversa está aberta, tudo o que chega já conta como lido.
    // O corte marca só o que chegou com a conversa fechada, e fica até a pessoa responder ou sair.
    var divider by rememberSaveable { mutableStateOf<String?>(null) }
    var dividerCount by rememberSaveable { mutableIntStateOf(0) }
    var returning by remember { mutableStateOf(true) }
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { returning = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes++ }
    LaunchedEffect(chat.messages.lastOrNull()?.id) {
        val last = chat.messages.lastOrNull()
        val first = chat.firstUnread.takeIf { returning }
        repository.markRead(chatId)
        Notifier.cancel(context, chatId)
        if (last?.mine == true) divider = null
        if (first != null) {
            divider = first
            dividerCount = chat.unread
            // Deixa o corte perto do topo. Se tudo couber na tela, a lista fica no fim como sempre.
            val height = snapshotFlow {
                // Só depois de medir o campo de mensagem, que cobre o fim da lista.
                val layout = listState.layoutInfo
                if (composerHeight == 0) 0 else layout.viewportSize.height - layout.beforeContentPadding - layout.afterContentPadding
            }.first { it > 0 }
            val index = messages.indexOfFirst { it.id == first }.coerceAtLeast(0) + 1 // a posição 0 é a de quem está digitando
            listState.scrollToItem(index, -(height * 7 / 10))
            // Com o corte já desenhado, confere se ele aparece: uma foto é alta e o empurraria para fora.
            repeat(2) { withFrameNanos {} }
            val layout = listState.layoutInfo
            val item = layout.visibleItemsInfo.find { it.index == index }
            if (item != null) {
                val hidden = item.offset + item.size - (layout.viewportEndOffset - layout.afterContentPadding)
                if (hidden > 0) listState.scrollToItem(index, hidden - item.offset)
            }
        } else if (last?.mine == true || listState.firstVisibleItemIndex <= 2) {
            listState.animateScrollToItem(0) // quem está lendo o que veio antes não é puxado para o fim
        }
    }
    LaunchedEffect(resumes) {
        delay(1_500)
        returning = false
    }

    var showingCode by rememberSaveable { mutableStateOf(false) }
    val group = chat.group
    val canWrite = group?.left != true && chat.contact.reachable
    val onHeader = onDetails.takeIf { !repository.demo }
    val onNote = when {
        repository.demo || chat.contact.isSelf -> null
        group != null -> onDetails
        else -> ({ showingCode = true })
    }
    if (showingCode) {
        SecurityDialog(chat.contact.name, remember(chat.messages.size) { repository.securityCode(chatId) }) { showingCode = false }
    }

    val recorder = remember { AudioRecorder(context) }
    val playback = rememberPlayback()
    DisposableEffect(Unit) {
        onDispose { recorder.cancel() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        recorder.stop()
    }
    var viewing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var preview by remember { mutableStateOf<FileDraft?>(null) }
    var replyingTo by rememberSaveable { mutableStateOf<String?>(null) }
    var reactionsOf by rememberSaveable { mutableStateOf<String?>(null) }
    var scheduling by rememberSaveable { mutableStateOf<String?>(null) }
    var scheduledCount by remember { mutableIntStateOf(0) }
    var showingScheduled by rememberSaveable { mutableStateOf(false) }
    val scheduled = repository.scheduled.collectAsStateWithLifecycle().value[chatId].orEmpty()
    var optionsFor by rememberSaveable { mutableStateOf<String?>(null) }
    var attaching by rememberSaveable { mutableStateOf(false) }
    var unblocking by rememberSaveable { mutableStateOf(false) }
    var reporting by rememberSaveable { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf(emptyList<FileDraft>()) }
    var sendingContact by remember { mutableStateOf<SharedContact?>(null) }
    val pickPhone = rememberPickPhone { sendingContact = it }
    var locating by rememberSaveable { mutableStateOf(false) }
    val pickFiles = rememberPickFiles { files = it }
    val saveFile = rememberSaveFile()
    PhotoSourceSheet(
        attaching,
        onDismiss = { attaching = false },
        more = {
            SourceRow(PhupIcons.File, "Arquivo") {
                attaching = false
                pickFiles()
            }
            SourceRow(PhupIcons.Person, "Contato") {
                attaching = false
                pickPhone()
            }
            SourceRow(PhupIcons.Pin, "Localização") {
                attaching = false
                locating = true
            }
        },
        gifs = true,
        onPhoto = { preview = it },
    )
    if (locating) {
        LocationSheet(chat.contact, onDismiss = { locating = false }) { place, liveFor ->
            repository.sendLocation(chatId, place, liveFor, replyingTo)
            replyingTo = null
        }
    }
    sendingContact?.let { contact ->
        SendContactDialog(contact, chat.contact.name, onDismiss = { sendingContact = null }) {
            repository.sendContact(chatId, contact, replyingTo)
            replyingTo = null
            sendingContact = null
        }
    }
    if (files.isNotEmpty()) {
        SendFilesDialog(files, chat.contact.name, onDismiss = {
            files.forEach { deleteFile(it.source) }
            files = emptyList()
        }) {
            files.forEach { repository.sendFile(chatId, it, caption = "", replyingTo) }
            replyingTo = null
            files = emptyList()
        }
    }
    val sharing = repository.sharing.collectAsStateWithLifecycle().value.find { it.chatId == chatId }

    Box(Modifier.fillMaxSize().background(PhupColors.ChatBackground).imePadding()) {
        Box(Modifier.fillMaxSize().backdropSource(backdrop).background(PhupColors.ChatBackground)) {
            Column {
                ChatHeader(chat.contact, group, typing[chatId], onBack, onCall, onHeader)
                val call = ongoing.collectAsStateWithLifecycle().value[chatId]
                if (call != null && group?.left == false) JoinBar(call, group) { onCall(chatId, call.video) }
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.Bottom),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 12.dp,
                        bottom = with(LocalDensity.current) { composerHeight.toDp() } + 8.dp,
                    ),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // Sempre presente, com ou sem ninguém digitando, para as posições da lista não mudarem.
                    item(key = "digitando") { TypingBubble(typing[chatId] != null) }
                    itemsIndexed(messages, key = { _, it -> it.id }) { index, message ->
                        Column(Modifier.animateItem()) {
                            // A lista está invertida: o próximo item é a mensagem anterior.
                            if (messages.getOrNull(index + 1)?.day != message.day) DayChip(message.day)
                            if (message.id == divider) NewMessages(dividerCount)
                            val content = message.content
                            if (content is Content.Notice) {
                                SystemNote(content.text, onNote)
                            } else if (content is Content.Call) {
                                SystemNote("${content.summary()}\n${message.time}") { onCall(chatId, content.video) }
                            } else {
                                val previous = messages.getOrNull(index + 1)
                                val sameAuthor = previous != null && previous.author == message.author &&
                                    previous.day == message.day && previous.content !is Content.Notice && previous.content !is Content.Call
                                Bubble(message, showAuthor = !sameAuthor || message.id == divider, showTicks = !chat.contact.isSelf, playback,
                                    onOptions = { optionsFor = message.id }.takeIf { !repository.demo },
                                    onReply = { replyingTo = message.id }.takeIf { !repository.demo && canWrite && message.canQuote },
                                    onReactions = { reactionsOf = message.id },
                                    onQuote = { id ->
                                        val position = messages.indexOfFirst { it.id == id }
                                        if (position >= 0) scope.launch { listState.animateScrollToItem(position, -300) }
                                    },
                                    marker = chat.contactOf(message, me),
                                    onOpen = {
                                        val attachment = content as? Content.File
                                        val file = attachment?.file
                                        when {
                                            content is Content.Location -> onMap(message.id)
                                            file is MediaFile.Ready -> openFile(context, file.path, attachment.name)
                                            file == MediaFile.Waiting -> repository.download(chatId, message.id)
                                        }
                                    },
                                    onStop = { repository.stopSharing(chatId) },
                                ) { path, caption ->
                                    viewing = path to caption
                                }
                            }
                        }
                    }
                    if (!repository.demo) {
                        item(key = "criptografia") {
                            SystemNote(
                                when {
                                    chat.contact.isSelf ->
                                        "Guarde aqui recados, fotos, áudios e arquivos. Eles ficam só neste aparelho e não passam pelo servidor."
                                    group != null -> "As mensagens são criptografadas de ponta a ponta. Só quem está no grupo consegue ler."
                                    else -> "As mensagens são criptografadas de ponta a ponta. Só você e ${chat.contact.name} conseguem ler."
                                },
                                onNote,
                            )
                        }
                    }
                }
            }
        }
        if (group?.left == true) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { composerHeight = it.height }
                    .navigationBarsPadding()
                    .padding(10.dp),
            ) { SystemNote("Você não está mais neste grupo e não pode escrever aqui.", onClick = null) }
        } else if (!chat.contact.reachable) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { composerHeight = it.height }
                    .navigationBarsPadding()
                    .padding(10.dp),
            ) {
                if (chat.contact.gone) {
                    SystemNote("Esta pessoa excluiu a conta. O histórico continua só com você.", onClick = null)
                } else {
                    SystemNote("Você bloqueou ${chat.contact.name}. Toque para desbloquear.") { unblocking = true }
                }
            }
        } else {
            Composer(
                repository = repository,
                backdrop = backdrop,
                recorder = recorder,
                onType = { repository.onTyping(chatId) },
                onSend = { text, preview ->
                    repository.send(chatId, text, replyingTo, preview)
                    replyingTo = null
                },
                onSchedule = { text: String -> scheduling = text }.takeIf { !repository.demo },
                clearWhen = scheduledCount,
                above = {
                    if (sharing != null) SharingPill(sharing.until) { repository.stopSharing(chatId) }
                    if (scheduled.isNotEmpty()) ScheduledPill(scheduled) { showingScheduled = true }
                    chat.messages.find { it.id == replyingTo }?.let { quoted ->
                        ReplyBar(if (quoted.mine) "Você" else quoted.author ?: chat.contact.name, quoted.content.summary()) { replyingTo = null }
                    }
                },
                onAttach = { if (repository.demo) context.notReady() else attaching = true },
                onRecord = rememberStartRecording(recorder, onStart = playback::pause)
                    .let { start -> { if (repository.demo) context.notReady() else start() } },
                onSendFile = {
                    repository.sendFile(chatId, it, caption = "", replyingTo)
                    replyingTo = null
                },
                onGif = {
                    repository.sendGif(chatId, it, replyingTo)
                    replyingTo = null
                },
                onPhoto = { preview = it },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { composerHeight = it.height },
            )
        }
        val far by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }
        if (far) {
            RoundButton(
                PhupIcons.Down, "Ir para a última mensagem",
                { scope.launch { listState.animateScrollToItem(0) } },
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = with(LocalDensity.current) { composerHeight.toDp() } + 4.dp)
                    .shadow(4.dp, CircleShape),
                background = Color.White, tint = PhupColors.Accent,
            )
        }
        preview?.let { photo ->
            PhotoPreview(
                photo,
                onCancel = {
                    deleteFile(photo.source)
                    preview = null
                },
                onSend = {
                    repository.sendFile(chatId, photo, it, replyingTo)
                    replyingTo = null
                    preview = null
                },
            )
        }
        chat.messages.find { it.id == optionsFor }?.let { message ->
            MessageOptions(
                message,
                canAnswer = message.canQuote && canWrite,
                onReply = { replyingTo = message.id },
                onReact = { repository.react(chatId, message.id, it) },
                canEraseForAll = message.mine && message.content !is Content.Erased && !chat.contact.isSelf && canWrite,
                onSaveFile = saveFile,
                onKeepSticker = { path ->
                    scope.launch {
                        val kept = repository.stickers.keep(path)
                        Toast.makeText(context, if (kept) "Guardado nos seus stickers" else "Não foi possível guardar o sticker", Toast.LENGTH_SHORT).show()
                    }
                },
                onReport = { reporting = message.id }.takeIf { !message.mine && message.content.isReportable },
                onDismiss = { optionsFor = null },
            ) { everyone ->
                playback.stop()
                repository.eraseMessage(chatId, message.id, everyone)
            }
        }
        chat.messages.find { it.id == reactionsOf && it.reactions.isNotEmpty() }?.let { message ->
            ReactionsSheet(message.reactions, onDismiss = { reactionsOf = null }) {
                repository.react(chatId, message.id, null)
                reactionsOf = null
            }
        }
        scheduling?.let { text ->
            ScheduleSheet(onDismiss = { scheduling = null }) { at ->
                repository.schedule(chatId, text, at, replyingTo)
                replyingTo = null
                scheduling = null
                scheduledCount++ // limpa o campo de mensagem
            }
        }
        if (showingScheduled && scheduled.isNotEmpty()) {
            ScheduledSheet(scheduled, { showingScheduled = false }, repository::sendScheduledNow, repository::cancelScheduled)
        }
        viewing?.let { (path, caption) -> PhotoViewer(path, caption) { viewing = null } }
    }
    if (unblocking) BlockDialog(chat.contact, repository) { unblocking = false }
    chat.messages.find { it.id == reporting }?.let { message ->
        ReportSheet(
            repository, chatId, message.author ?: chat.contact.name,
            messageId = message.id, canBlock = group == null && chat.contact.reachable,
        ) { reporting = null }
    }
}

private val Content.isReportable
    get() = this is Content.Text || this is Content.Photo || this is Content.Audio || this is Content.File || this is Content.Location ||
        this is Content.Sticker || this is Content.Gif || this is Content.Person

/** Já chegou ao servidor e ainda tem conteúdo: dá para citar e reagir. */
private val Message.canQuote
    get() = delivery != Delivery.Pending && delivery != Delivery.Failed &&
        content.isReportable

/** O que está sendo respondido, acima do campo de mensagem. */
@Composable
private fun ReplyBar(author: String, text: String, onCancel: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
            Text("Respondendo a $author", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PhupColors.Accent)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        RoundButton(PhupIcons.Close, "Cancelar resposta", onCancel, tint = PhupColors.Muted)
    }
}

/** Aparece ao segurar uma mensagem. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageOptions(
    message: Message,
    canAnswer: Boolean,
    onReply: () -> Unit,
    onReact: (String?) -> Unit,
    canEraseForAll: Boolean,
    onSaveFile: (path: String, name: String) -> Unit,
    onKeepSticker: (path: String) -> Unit,
    onReport: (() -> Unit)?,
    onDismiss: () -> Unit,
    onErase: (everyone: Boolean) -> Unit,
) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val save = rememberSavePhoto()
    val content = message.content
    val text = when (content) {
        is Content.Text -> content.text
        is Content.Photo -> content.caption
        is Content.Person -> content.contact.phones.joinToString("\n")
        else -> ""
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
            if (canAnswer) {
                EmojiPicker(message.reactions.find { it.mine }?.emoji) {
                    onReact(it)
                    onDismiss()
                }
                ActionRow(PhupIcons.Reply, "Responder") {
                    onReply()
                    onDismiss()
                }
            }
            if (text.isNotBlank()) {
                ActionRow(PhupIcons.Copy, if (content is Content.Person) "Copiar número" else "Copiar texto") {
                    clipboard.setPrimaryClip(ClipData.newPlainText("Mensagem", text))
                    onDismiss()
                }
            }
            val file = (content as? Content.Photo)?.file
            if (file is MediaFile.Ready) {
                ActionRow(PhupIcons.Download, "Salvar na galeria") { save(file.path) }
            }
            val attachment = (content as? Content.File)?.file
            if (content is Content.File && attachment is MediaFile.Ready) {
                ActionRow(PhupIcons.Download, "Salvar no celular") {
                    onSaveFile(attachment.path, content.name)
                    onDismiss()
                }
            }
            val moving = (content as? Content.Sticker)?.file ?: (content as? Content.Gif)?.file
            if (moving is MediaFile.Ready) {
                ActionRow(PhupIcons.Download, if (content is Content.Sticker) "Guardar nos meus stickers" else "Salvar no celular") {
                    if (content is Content.Sticker) onKeepSticker(moving.path) else onSaveFile(moving.path, "Phup.gif")
                    onDismiss()
                }
            }
            if (onReport != null) {
                ActionRow(PhupIcons.Alert, "Denunciar", danger = true) {
                    onReport()
                    onDismiss()
                }
            }
            ActionRow(PhupIcons.Trash, "Apagar para mim", danger = true) {
                onErase(false)
                onDismiss()
            }
            if (canEraseForAll) {
                ActionRow(PhupIcons.Trash, "Apagar para todos", danger = true) {
                    onErase(true)
                    onDismiss()
                }
            }
        }
    }
}

@Composable
private fun ChatHeader(
    contact: Contact,
    group: GroupInfo?,
    typing: String?,
    onBack: () -> Unit,
    onCall: (String, Boolean) -> Unit,
    onDetails: (() -> Unit)?,
) {
    val status = when {
        group != null -> group.members.sortedBy { it.isMe }.joinToString { if (it.isMe) "você" else it.name.substringBefore(' ') }
        contact.isSelf -> "recados para você"
        contact.isGroup -> "grupo"
        contact.blocked -> "contato bloqueado"
        contact.gone -> "não está mais no Phup"
        contact.username != null -> "@${contact.username}"
        else -> ""
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(HeaderShape)
            .background(PhupColors.Header)
            .statusBarsPadding()
            .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(PhupIcons.Back, "Voltar", onBack)
        Avatar(contact, 36.dp)
        Column(
            Modifier
                .weight(1f)
                .clickable(
                    enabled = onDetails != null,
                    onClickLabel = if (group != null) "Ver o grupo" else "Ver perfil",
                ) { onDetails?.invoke() }
                .padding(start = 9.dp),
        ) {
            Text(
                contact.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = PhupColors.OnHeader,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (typing != null) {
                TypingLabel(typing, PhupColors.OnHeader)
            } else {
                Text(
                    status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = PhupColors.OnHeaderMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val canCall = if (contact.isGroup) group != null && !group.left && group.members.size > 1 else !contact.isSelf && contact.reachable
        if (canCall) {
            RoundButton(PhupIcons.Video, "Chamada de vídeo", { onCall(contact.id, true) })
            RoundButton(PhupIcons.Phone, "Chamada de voz", { onCall(contact.id, false) })
        }
    }
}

/** O grupo está em uma chamada, e dá para entrar nela. */
@Composable
private fun JoinBar(call: OngoingCall, group: GroupInfo, onJoin: () -> Unit) {
    val names = group.members.filter { it.id in call.people }.joinToString { it.name.substringBefore(' ') }
    Text(
        "${if (call.video) "Chamada de vídeo" else "Chamada de voz"} com $names. ${if (call.full) "Está cheia." else "Toque para entrar."}",
        style = MaterialTheme.typography.labelLarge,
        color = Color.White,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .background(PhupColors.Answer)
            .clickable(enabled = !call.full, role = Role.Button, onClick = onJoin)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/** Aviso do próprio app no meio da conversa. */
@Composable
private fun SystemNote(text: String, onClick: (() -> Unit)?) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = PhupColors.OnNote,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(PhupColors.Note)
                .clickable(enabled = onClick != null) { onClick?.invoke() }
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

@Composable
fun SecurityDialog(name: String, code: String?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Código de segurança", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (code == null) {
                    Text("O código aparece depois da primeira mensagem.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    remember(code) { sealOf(code) }?.let { Seal(it, Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))) }
                    Text(
                        code.split(' ').chunked(4).joinToString("\n") { it.joinToString("  ") },
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum", lineHeight = 30.sp),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "O mesmo desenho e os mesmos números aparecem no aparelho de $name, no perfil com o seu nome. " +
                            "Compare pessoalmente ou em uma ligação: se forem iguais, ninguém está no meio da conversa.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Fechar") } },
    )
}

/** O corte entre o que já foi lido e o que chegou depois. */
@Composable
private fun NewMessages(count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val line = Modifier.weight(1f).height(1.dp).background(PhupColors.Accent.copy(alpha = 0.35f))
        Box(line)
        Text(
            if (count == 1) "1 mensagem nova" else "$count mensagens novas",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = PhupColors.Accent,
        )
        Box(line)
    }
}

@Composable
private fun DayChip(day: String) {
    Box(Modifier.fillMaxWidth().padding(bottom = 5.dp), contentAlignment = Alignment.Center) {
        Text(
            day,
            style = MaterialTheme.typography.labelMedium,
            color = PhupColors.OnNote,
            modifier = Modifier.clip(CircleShape).background(PhupColors.Note).padding(horizontal = 11.dp, vertical = 3.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    message: Message,
    showAuthor: Boolean,
    showTicks: Boolean,
    playback: AudioPlayback,
    onOptions: (() -> Unit)?,
    onReply: (() -> Unit)?,
    onReactions: () -> Unit,
    onQuote: (String) -> Unit,
    marker: Contact,
    onOpen: () -> Unit,
    onStop: () -> Unit,
    onOpenPhoto: (path: String, caption: String) -> Unit,
) {
    val mine = message.mine
    val content = message.content
    val framed = content is Content.Photo || content is Content.Location || content is Content.Gif
    val loose = content is Content.Sticker
    val emojis = rememberEmojis()
    val big = remember(content, emojis) { if (content is Content.Text) Emojis.countOnly(content.text) in 1..3 else false }
    val reach = with(LocalDensity.current) { 56.dp.toPx() }
    var pulled by remember { mutableFloatStateOf(0f) }
    val dragging = rememberDraggableState { pulled = (pulled + it).coerceIn(0f, reach * 1.2f) }
    Column(
        Modifier
            .fillMaxWidth()
            .draggable(
                dragging, Orientation.Horizontal,
                enabled = onReply != null,
                onDragStopped = {
                    if (pulled >= reach) onReply?.invoke()
                    pulled = 0f
                },
            ),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        Column(
            Modifier
                .offset { IntOffset(pulled.roundToInt(), 0) }
                .widthIn(max = 280.dp)
                .clip(if (mine) MineShape else TheirShape)
                .background(if (loose) Color.Transparent else if (mine) PhupColors.Mine else Color.White)
                .combinedClickable(
                    interactionSource = null,
                    indication = null,
                    enabled = onOptions != null,
                    onLongClickLabel = "Opções",
                    onLongClick = onOptions,
                    onClick = {},
                )
                .padding(if (framed) PaddingValues(4.dp) else PaddingValues(11.dp, 7.dp, 11.dp, 6.dp)),
        ) {
            message.author?.takeIf { showAuthor }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelLarge,
                    color = PhupColors.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (framed) Modifier.padding(start = 7.dp, top = 3.dp, bottom = 3.dp) else Modifier,
                )
            }
            message.replyTo?.let { Quote(it, mine, onQuote) }
            when (content) {
                is Content.Text -> if (big) {
                    Text(content.text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 40.sp, lineHeight = 50.sp))
                } else {
                    content.link?.let { LinkCard(it, mine, onOptions) }
                    MessageText(content.text, mine, onOptions)
                }
                is Content.Person -> ContactContent(content.contact, mine, onOptions)
                is Content.Unreadable, is Content.Erased -> Text(
                    content.summary(),
                    style = MaterialTheme.typography.bodyLarge,
                    fontStyle = FontStyle.Italic,
                    color = if (mine) PhupColors.MineMuted else PhupColors.Muted,
                )
                is Content.Notice, is Content.Call -> Unit // aparecem fora do balão
                is Content.Audio -> AudioContent(content, mine, playback)
                is Content.Photo -> PhotoContent(content, mine, onOptions) { onOpenPhoto(it, content.caption) }
                is Content.File -> FileContent(content, mine, onOptions, onOpen)
                is Content.Sticker -> StickerContent(content, onOptions)
                is Content.Gif -> GifContent(content, onOptions)
                is Content.Location -> LocationContent(content, mine, marker, onOptions, onOpen, onStop)
            }
            Row(
                Modifier.align(Alignment.End).padding(top = 1.dp, end = if (framed) 7.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    message.time,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Normal,
                    color = if (mine) PhupColors.MineMuted else PhupColors.Muted,
                )
                if (mine && showTicks && content !is Content.Erased) {
                    // O relógio só aparece se demorar. O lugar fica guardado para o balão não mudar de tamanho.
                    var late by remember { mutableStateOf(System.currentTimeMillis() - message.sentAt > CLOCK_AFTER) }
                    if (!late) {
                        LaunchedEffect(Unit) {
                            delay(CLOCK_AFTER)
                            late = true
                        }
                    }
                    if (message.delivery == Delivery.Pending && !late) {
                        Box(Modifier.size(16.dp))
                    } else {
                        Ticks(message.delivery, read = PhupColors.MineAccent, delivered = PhupColors.MineMuted)
                    }
                }
            }
        }
        if (message.reactions.isNotEmpty()) {
            ReactionPill(message.reactions, onReactions, Modifier.padding(horizontal = 8.dp).offset(y = (-5).dp))
        }
    }
}

@Composable
private fun Quote(reply: Reply, mine: Boolean, onOpen: (String) -> Unit) {
    Column(
        Modifier
            .padding(bottom = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (mine) PhupColors.Quote else PhupColors.Note)
            .clickable(enabled = reply.id != null, onClickLabel = "Ver mensagem") { reply.id?.let(onOpen) }
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(
            reply.author,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = if (mine) PhupColors.MineAccent else PhupColors.OnNote,
        )
        Text(
            reply.text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (mine) PhupColors.OnMine else PhupColors.OnNote,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Composer(
    repository: ChatRepository,
    backdrop: Backdrop,
    recorder: AudioRecorder,
    onType: () -> Unit,
    onSend: (text: String, preview: Boolean) -> Unit,
    onSchedule: ((String) -> Unit)?,
    clearWhen: Int,
    above: @Composable ColumnScope.() -> Unit,
    onAttach: () -> Unit,
    onRecord: () -> Unit,
    /** Áudio, sticker ou GIF. */
    onSendFile: (FileDraft) -> Unit,
    onGif: (RemoteGif) -> Unit,
    /** Uma foto colada ou mandada pelo teclado. */
    onPhoto: (FileDraft) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberTextFieldState()
    val draft = state.text
    LaunchedEffect(clearWhen) { if (clearWhen > 0) state.clearText() }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.drop(1).collect { if (it.isNotBlank()) onType() }
    }
    val link = rememberDraftLink(repository.linkPreviews) { state.text.toString() }
    val recording = recorder.active
    val canSend = recording || draft.isNotBlank()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var panel by rememberSaveable { mutableStateOf(false) }
    // O painel fica do tamanho do teclado, para a conversa não pular na troca.
    val density = LocalDensity.current
    val ime = with(density) { (WindowInsets.ime.getBottom(this) - WindowInsets.navigationBars.getBottom(this)).toDp() }
    var panelHeight by rememberSaveable { mutableFloatStateOf(300f) }
    if (!panel && ime.value > panelHeight) panelHeight = ime.value.coerceAtMost(360f)
    BackHandler(panel) { panel = false }
    LaunchedEffect(recording) { if (recording) panel = false }
    val receiver = remember {
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                if (!transferableContent.hasMediaType(MediaType.Image)) return transferableContent
                return transferableContent.consume { item ->
                    val uri = item.uri ?: return@consume false
                    scope.launch {
                        importPicture(context, uri, stickers = true)
                            .onSuccess { if (it.type == FileType.Photo) onPhoto(it) else onSendFile(it) }
                            .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                    }
                    true
                }
            }
        }
    }
    val glass = Modifier
        .heightIn(min = 48.dp)
        .liquidGlass(backdrop, cornerRadius = 24.dp, tint = Color.White.copy(alpha = 0.70f))
        .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)

    Column(
        modifier.fillMaxWidth().navigationBarsPadding().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        above()
        link.preview?.takeIf { !link.dismissed && !recording }?.let { LinkBar(it) { link.dismissed = true } }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (recording) {
                Row(Modifier.weight(1f).then(glass), verticalAlignment = Alignment.CenterVertically) { RecordingBar(recorder) }
            } else {
                BasicTextField(
                    state,
                    inputTransformation = InputTransformation.maxLength(MAX_TEXT),
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = PhupColors.Ink),
                    cursorBrush = SolidColor(PhupColors.Accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier
                        .weight(1f)
                        .contentReceiver(receiver)
                        .focusRequester(field)
                        .onFocusChanged { if (it.isFocused) panel = false },
                    decorator = { inner ->
                        Row(glass, verticalAlignment = Alignment.CenterVertically) {
                            RoundButton(PhupIcons.Plus, "Anexar", onAttach, tint = PhupColors.Accent)
                            Box(Modifier.weight(1f)) {
                                if (draft.isEmpty()) {
                                    Text("Mensagem", style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
                                }
                                inner()
                            }
                            if (onSchedule != null && draft.isNotBlank()) {
                                RoundButton(PhupIcons.Clock, "Agendar", { onSchedule(draft.toString()) }, tint = PhupColors.Accent)
                            }
                            RoundButton(
                                if (panel) PhupIcons.Keyboard else PhupIcons.Smile,
                                if (panel) "Voltar ao teclado" else "Emojis, stickers e GIFs",
                                {
                                    if (panel) {
                                        field.requestFocus()
                                        keyboard?.show()
                                    } else if (repository.demo) {
                                        context.notReady()
                                    } else {
                                        focus.clearFocus()
                                        panel = true
                                    }
                                },
                                tint = PhupColors.Accent,
                            )
                        }
                    },
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .liquidGlass(
                        backdrop,
                        cornerRadius = 24.dp,
                        tint = PhupColors.Action.copy(alpha = 0.90f),
                        glow = PhupColors.Action.copy(alpha = 0.22f),
                        shadow = PhupColors.Ink,
                    )
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        when {
                            recording -> recorder.finish()?.let(onSendFile)
                                ?: Toast.makeText(context, "Gravação muito curta", Toast.LENGTH_SHORT).show()
                            canSend -> {
                                onSend(state.text.toString(), !link.dismissed)
                                state.clearText()
                            }
                            else -> onRecord()
                        }
                    },
            ) {
                Icon(
                    if (canSend) PhupIcons.Send else PhupIcons.Mic,
                    contentDescription = if (canSend) "Enviar" else "Gravar áudio",
                    tint = PhupColors.OnAction,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
        if (panel) {
            FunPanel(
                repository, panelHeight.dp,
                onEmoji = { emoji ->
                    state.edit {
                        if (length - selection.length + emoji.length <= MAX_TEXT) {
                            val at = selection.min
                            replace(selection.min, selection.max, emoji)
                            placeCursorBeforeCharAt(at + emoji.length)
                        }
                    }
                },
                onErase = {
                    state.edit {
                        val end = selection.max
                        val start = if (selection.collapsed) end - (Emojis.pieces(asCharSequence().substring(0, end)).lastOrNull()?.length ?: 0) else selection.min
                        delete(start, end)
                        placeCursorBeforeCharAt(start)
                    }
                },
                onSend = onSendFile,
                onGif = onGif,
            )
        }
    }
}
