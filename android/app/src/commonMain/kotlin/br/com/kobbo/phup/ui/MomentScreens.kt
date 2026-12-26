package br.com.kobbo.phup.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.MediaFile
import br.com.kobbo.phup.data.Moment
import br.com.kobbo.phup.data.MomentGroup
import br.com.kobbo.phup.data.Profile
import br.com.kobbo.phup.data.nowMillis
import br.com.kobbo.phup.media.deleteFile
import br.com.kobbo.phup.media.rememberPhoto
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource

/** As respostas e reações que ficam à mão. */
val QUICK_EMOJIS = listOf("❤️", "😂", "👍", "😮", "😢", "🙏")

private const val SHOW_FOR = 5_000f

/** "há 12 min", sempre em dia enquanto a tela está aberta. */
@Composable
private fun age(createdAt: Long): String {
    val now by produceState(nowMillis(), createdAt) {
        while (true) {
            delay(30_000)
            value = nowMillis()
        }
    }
    val minutes = (now - createdAt) / 60_000
    return when {
        minutes < 1 -> "agora"
        minutes < 60 -> "há $minutes min"
        else -> "há ${minutes / 60} h"
    }
}

private fun views(count: Int) = if (count == 1) "1 pessoa viu" else "$count pessoas viram"

@Composable
fun MomentsTab(me: Profile, groups: List<MomentGroup>, onNew: () -> Unit, onOpen: (String) -> Unit) {
    val mine = groups.find { it.mine }
    val (seen, news) = groups.filterNot { it.mine }.partition { it.allSeen }
    TabPage(header = { PageTitle("Momentos") }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(listPadding())) {
            Row(
                Modifier
                    .padding(horizontal = 12.dp)
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(PhupColors.Card)
                    .clickable { if (mine == null) onNew() else onOpen(mine.contact.id) }
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // O aro mostra que há algo publicado.
                Box(if (mine == null) Modifier else Modifier.border(2.dp, PhupColors.Accent, CircleShape).padding(4.dp)) {
                    MyAvatar(me, 42)
                }
                Column(Modifier.weight(1f)) {
                    Text(if (mine != null && mine.moments.size > 1) "Seus momentos" else "Seu momento", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            mine == null -> "Uma foto que some em 24 horas"
                            mine.moments.any { it.failed } -> "Uma foto não foi publicada"
                            mine.moments.any { it.sending } -> "Publicando…"
                            else -> {
                                val people = mine.moments.flatMap { it.viewers }.distinct().size
                                if (people == 0) "Ninguém viu ainda" else views(people)
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = PhupColors.Muted,
                    )
                }
                if (mine != null) RoundButton(PhupIcons.Plus, "Publicar outro", onNew, background = PhupColors.Soft, tint = PhupColors.Accent)
            }
            if (news.isEmpty() && seen.isEmpty()) {
                EmptyText("Os momentos das pessoas com quem você conversa aparecem aqui.")
                return@Column
            }
            MomentGrid("Novidades", news, onOpen)
            MomentGrid("Já vistos", seen, onOpen)
        }
    }
}

@Composable
private fun MomentGrid(title: String, groups: List<MomentGroup>, onOpen: (String) -> Unit) {
    if (groups.isEmpty()) return
    SectionTitle(title, Modifier.padding(start = 12.dp, top = 12.dp))
    Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(2) { column ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.forEachIndexed { index, group ->
                    // Alturas alternadas, como em um mural.
                    val height = if (index % 4 == 0 || index % 4 == 3) 250 else 214
                    if (index % 2 == column) MomentCard(group, height) { onOpen(group.contact.id) }
                }
            }
        }
    }
}

@Composable
private fun MomentCard(group: MomentGroup, height: Int, onClick: () -> Unit) {
    val cover = group.moments.firstOrNull { !it.seen } ?: group.moments.last()
    Box(
        Modifier
            .fillMaxWidth()
            .height(height.dp)
            .clip(CardShape)
            .background(PhupColors.Note)
            .clickable(onClickLabel = "Ver momento", onClick = onClick),
    ) {
        MomentPhoto(cover.photo, 600, ContentScale.Crop)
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
            Avatar(group.contact, 28.dp)
            Column {
                Text(group.contact.name.substringBefore(' '), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                Text(
                    age(cover.createdAt) + if (group.moments.size > 1) ", ${group.moments.size} fotos" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = PhupColors.Muted,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MomentPhoto(photo: MediaFile, side: Int, scale: ContentScale, description: String? = null) {
    when (photo) {
        is MediaFile.Ready -> {
            val image by rememberPhoto(photo.path, side)
            image?.let { Image(it, description, Modifier.fillMaxSize(), contentScale = scale) }
        }
        is MediaFile.Demo -> Image(painterResource(photo.image!!), description, Modifier.fillMaxSize(), contentScale = scale)
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = PhupColors.Accent) }
    }
}

/** Mostra os momentos de uma pessoa em sequência e segue para a próxima que tem novidade. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MomentScreen(repository: ChatRepository, startWith: String, onClose: () -> Unit) {
    val groups by repository.moments.collectAsStateWithLifecycle()
    var person by rememberSaveable { mutableStateOf(startWith) }
    val group = groups.find { it.contact.id == person }
    var momentId by rememberSaveable(person) { mutableStateOf(group?.moments?.let { all -> all.firstOrNull { !it.seen } ?: all.first() }?.id) }
    val index = group?.moments?.indexOfFirst { it.id == momentId } ?: -1
    // Venceu ou foi apagado enquanto estava aberto.
    if (group == null || index < 0) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val moment = group.moments[index]
    var progress by remember(moment.id) { mutableFloatStateOf(0f) }
    var holding by remember { mutableStateOf(false) }
    var away by remember { mutableStateOf(false) }
    var showingViewers by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val platform = rememberPlatform()
    val ready = moment.photo is MediaFile.Ready || moment.photo is MediaFile.Demo
    val paused = holding || away || typing || showingViewers || deleting || !ready
    LightStatusBarIcons()
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { away = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { away = false }

    val following = group.moments.getOrNull(index + 1)?.id
    val before = group.moments.getOrNull(index - 1)?.id
    val someoneElse = groups.find { !group.mine && !it.mine && !it.allSeen && it.contact.id != person }?.contact?.id
    val onNext by rememberUpdatedState {
        when {
            typing -> focus.clearFocus()
            following != null -> momentId = following
            someoneElse != null -> person = someoneElse
            else -> onClose()
        }
    }
    val onPrevious by rememberUpdatedState {
        if (typing) {
            focus.clearFocus()
            return@rememberUpdatedState
        }
        progress = 0f
        if (before != null) momentId = before
    }

    if (ready && !group.mine) LaunchedEffect(moment.id) { repository.markMomentSeen(moment.id) }
    // Conta o tempo aqui, e não com uma animação, que o Android zera para quem desliga as animações.
    LaunchedEffect(moment.id, paused) {
        while (!paused) {
            delay(50)
            progress += 50 / SHOW_FOR
            if (progress >= 1f) {
                onNext()
                break
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        MomentPhoto(moment.photo, 1600, ContentScale.Fit, moment.caption.ifBlank { "Momento de ${group.contact.name}" })
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        holding = true
                        tryAwaitRelease()
                        holding = false
                    },
                    onLongPress = {}, // segurar só pausa
                    onTap = { if (it.x < size.width / 3) onPrevious() else onNext() },
                )
            },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                group.moments.forEachIndexed { position, _ ->
                    val filled = if (position < index) 1f else if (position > index) 0f else progress.coerceIn(0f, 1f)
                    Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.35f))) {
                        Box(Modifier.fillMaxWidth(filled).fillMaxHeight().background(Color.White))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(group.contact, 36.dp)
                Column(Modifier.weight(1f)) {
                    Text(if (group.mine) "Você" else group.contact.name, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1)
                    Text(age(moment.createdAt), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f))
                }
                if (group.mine) RoundButton(PhupIcons.Trash, "Apagar momento", { deleting = true }, tint = Color.White)
                RoundButton(PhupIcons.Close, "Fechar momento", onClose, tint = Color.White)
            }
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                .imePadding()
                .navigationBarsPadding()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (moment.caption.isNotBlank()) Text(moment.caption, style = MaterialTheme.typography.bodyLarge, color = Color.White)
            if (!group.mine && !repository.demo) {
                MomentReply(onFocus = { typing = it }) {
                    repository.replyToMoment(moment.id, it)
                    focus.clearFocus()
                    platform.toast("Resposta enviada")
                }
            }
            if (group.mine) {
                TextButton({ showingViewers = true }, enabled = moment.viewers.isNotEmpty()) {
                    Text(momentStatus(moment), color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    if (showingViewers) {
        ModalBottomSheet(onDismissRequest = { showingViewers = false }, containerColor = Color.White) {
            Text(views(moment.viewers.size), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            LazyColumn(Modifier.navigationBarsPadding()) {
                items(moment.viewers, key = { it.id }) { viewer ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(viewer, 42.dp)
                        Text(viewer.name, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
    if (deleting) {
        ConfirmDialog(
            title = "Apagar momento?",
            text = "Ele some do seu aparelho, do servidor e dos aparelhos de quem recebeu.",
            action = "Apagar",
            onDismiss = { deleting = false },
        ) { repository.deleteMoment(moment.id) }
    }
}

@Composable
private fun MomentReply(onFocus: (Boolean) -> Unit, onSend: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    val send = { reply: String ->
        onSend(reply)
        text = ""
    }
    if (focused && text.isEmpty()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            QUICK_EMOJIS.forEach { emoji ->
                Box(Modifier.size(48.dp).clip(CircleShape).clickable { send(emoji) }, contentAlignment = Alignment.Center) { Text(emoji, fontSize = 30.sp) }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        BasicTextField(
            value = text,
            onValueChange = { text = it.take(1_000) },
            maxLines = 4,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
            cursorBrush = SolidColor(Color.White),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.weight(1f).onFocusChanged {
                focused = it.isFocused
                onFocus(it.isFocused)
            },
        ) { field ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.35f))
                    .border(1.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 16.dp, vertical = 13.dp),
            ) {
                if (text.isEmpty()) Text("Responder", style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.85f))
                field()
            }
        }
        if (text.isNotBlank()) {
            RoundButton(PhupIcons.Send, "Enviar resposta", { send(text) }, size = 48.dp, background = PhupColors.Action, tint = PhupColors.OnAction)
        }
    }
}

private fun momentStatus(moment: Moment) = when {
    moment.failed -> "Não foi publicado: você já tem 30 momentos hoje"
    moment.sending -> "Publicando…"
    moment.viewers.isEmpty() -> "Ninguém viu ainda"
    else -> views(moment.viewers.size)
}

/** A foto antes de publicar, com quem vai receber. */
@Composable
fun NewMoment(repository: ChatRepository, photo: FileDraft, onClose: () -> Unit) {
    val audience by repository.momentAudience.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val count = audience.count { it.included }
    PhotoPreview(
        photo,
        onCancel = {
            deleteFile(photo.source)
            onClose()
        },
        sendLabel = "Publicar momento",
        canSend = count > 0,
        above = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        audience.isEmpty() -> "Converse com alguém primeiro: os momentos vão para essas pessoas."
                        count == 0 -> "Ninguém vai ver."
                        else -> "Some em 24 horas. Vai para $count ${if (count == 1) "pessoa" else "pessoas"}."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    modifier = Modifier.weight(1f),
                )
                if (audience.isNotEmpty()) TextButton({ choosing = true }) { Text("Escolher", color = Color.White) }
            }
        },
    ) {
        repository.postMoment(photo, it)
        onClose()
    }
    if (choosing) AudienceSheet(repository) { choosing = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudienceSheet(repository: ChatRepository, onDismiss: () -> Unit) {
    val audience by repository.momentAudience.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Text("Quem vê seus momentos", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Text(
            "Vale para este e para os próximos. Quem você desmarca não fica sabendo.",
            style = MaterialTheme.typography.bodyMedium,
            color = PhupColors.Muted,
            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
        )
        LazyColumn(Modifier.navigationBarsPadding()) {
            items(audience, key = { it.contact.id }) { person ->
                PersonChoice(person.contact, person.included) { repository.showMomentsTo(person.contact.id, it) }
            }
        }
    }
}
