package br.com.kobbo.phup.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.call.CallActivity
import br.com.kobbo.phup.call.CallCenter
import br.com.kobbo.phup.call.CallState
import br.com.kobbo.phup.call.Feed
import br.com.kobbo.phup.call.Phase
import br.com.kobbo.phup.call.RtcEngine
import br.com.kobbo.phup.call.status
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import kotlinx.coroutines.delay

/** O que os botões da chamada fazem. */
class CallActions(
    val onMute: (Boolean) -> Unit,
    val onSpeaker: (Boolean) -> Unit,
    val onHangUp: () -> Unit,
    /** Verdadeiro para atender mostrando a câmera. */
    val onAnswer: (Boolean) -> Unit = {},
    val onCamera: (Boolean) -> Unit = {},
    val onFlip: () -> Unit = {},
)

@Composable
fun CallScreen(center: CallCenter, rtc: RtcEngine, floating: Boolean, onAnswer: (Boolean) -> Unit, onCamera: (Boolean) -> Unit) {
    val state by center.state.collectAsStateWithLifecycle()
    // Ao acabar, a última imagem fica até a tela fechar.
    var last by remember { mutableStateOf(state) }
    state?.let { last = it }
    val call = last
    if (call == null) {
        Box(Modifier.fillMaxSize().background(PhupColors.Header))
        return
    }
    val seconds by produceState(0L, call.activeSince) {
        while (true) {
            value = call.activeSince?.let { (System.currentTimeMillis() - it) / 1_000 } ?: 0
            delay(500)
        }
    }
    val status = if (call.phase == Phase.Active) clock(seconds) else call.status()
    val actions = remember(center, onAnswer, onCamera) {
        CallActions(center::mute, center::speaker, { center.hangUp() }, onAnswer, onCamera, { center.flipCamera() })
    }
    val view = LocalView.current
    DisposableEffect(call.hasPicture) {
        view.keepScreenOn = call.hasPicture
        onDispose { view.keepScreenOn = false }
    }
    // Enquanto ninguém atende, quem liga se vê na tela inteira.
    val speaking = call.people.firstOrNull { it.camera }?.id
    val guest = remember(call.id, speaking) { speaking?.let(rtc::feedOf) }
    val big = when {
        call.group && call.theirCamera -> guest
        call.theirCamera -> rtc.theirs
        call.camera && call.activeSince == null -> rtc.mine
        else -> null
    }
    when {
        call.group && !floating && call.people.isNotEmpty() -> GroupCallView(call, status, rtc, actions)
        floating -> FloatingCall(call, big, rtc)
        big != null -> VideoCall(call, status, big, rtc, actions)
        else -> Box {
            CallView(call, status, state?.live != true, actions)
            if (call.camera) OwnPicture(call, rtc)
        }
    }
}

private val CallState.hasPicture get() = camera || theirCamera

/** A própria imagem aparece como em um espelho, só para a pessoa. */
@Composable
private fun CallPicture(call: CallState, feed: Feed, rtc: RtcEngine, modifier: Modifier) =
    key(feed) { VideoPicture(rtc.egl, feed, mirror = feed === rtc.mine && call.front, modifier) }

@Composable
private fun BoxScope.OwnPicture(call: CallState, rtc: RtcEngine) = CallPicture(
    call, rtc.mine, rtc,
    Modifier
        .align(Alignment.TopEnd)
        .statusBarsPadding()
        .padding(12.dp)
        .size(96.dp, 136.dp)
        .clip(RoundedCornerShape(18.dp))
        .background(Color.Black)
        .semantics { contentDescription = "Sua câmera" },
)

/** A janelinha por cima dos outros apps não tem botões. */
@Composable
private fun FloatingCall(call: CallState, big: Feed?, rtc: RtcEngine) {
    Box(Modifier.fillMaxSize().background(if (big != null) Color.Black else PhupColors.Header), contentAlignment = Alignment.Center) {
        if (big != null) CallPicture(call, big, rtc, Modifier.fillMaxSize()) else Avatar(call.contact, 64.dp)
    }
}

@Composable
private fun VideoCall(call: CallState, status: String, big: Feed, rtc: RtcEngine, actions: CallActions) {
    LightStatusBarIcons()
    val context = LocalContext.current
    var controls by remember { mutableStateOf(true) }
    // Durante a conversa, os botões saem da frente. Com o leitor de tela, ficam.
    val calm = call.phase == Phase.Active && call.theirCamera
    LaunchedEffect(calm, controls, call.camera, call.muted, call.speaker) {
        if (!calm) controls = true
        val reader = context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        if (calm && controls && !reader) {
            delay(5_000)
            controls = false
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        CallPicture(
            call, big, rtc,
            Modifier.fillMaxSize().clickable(
                interactionSource = null, indication = null, enabled = calm,
                onClickLabel = if (controls) "Esconder os botões" else "Mostrar os botões",
            ) { controls = !controls }.semantics {
                contentDescription = if (big === rtc.mine) "Sua câmera" else "Vídeo de ${call.contact.name}"
            },
        )
        // Mantém a hora e a bateria legíveis sobre um vídeo claro.
        Box(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.3f)).statusBarsPadding())
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopStart)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)))
                    .statusBarsPadding()
                    // À direita fica a própria imagem.
                    .padding(start = 20.dp, end = 124.dp, top = 12.dp, bottom = 48.dp),
            ) {
                Text(call.contact.name, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(status, style = MaterialTheme.typography.titleMedium, color = Color.White)
            }
        }
        if (call.camera && big !== rtc.mine) OwnPicture(call, rtc)
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(30.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(16.dp),
            ) {
                CallControls(call, ended = !call.live, actions, overVideo = true)
            }
        }
    }
}

/** Um quadro para cada pessoa, com a própria no fim. */
@Composable
private fun GroupCallView(call: CallState, status: String, rtc: RtcEngine, actions: CallActions) {
    LightStatusBarIcons()
    val tiles = call.people.map { it.id } + ME
    val columns = if (tiles.size <= 3) 1 else 2
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().padding(8.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(call.contact.name, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$status · ${tiles.size} pessoas", style = MaterialTheme.typography.titleMedium, color = Color.White)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in tiles.chunked(columns)) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (id in row) {
                        key(id) {
                            val tile = Modifier.weight(1f).fillMaxHeight()
                            val person = call.people.find { it.id == id }
                            if (person == null) {
                                Tile("Você", photo = null, rtc.mine.takeIf { call.camera }, call, rtc, tile, note = if (call.muted) "sem som" else null)
                            } else {
                                val feed = remember(call.id, id) { rtc.feedOf(id) }
                                Tile(person.name, person.photo, feed.takeIf { person.camera }, call, rtc, tile, note = if (person.connected) null else "conectando…")
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CallControls(call, ended = !call.live, actions, overVideo = true)
        }
    }
}

private const val ME = "eu"

@Composable
private fun Tile(name: String, photo: String?, feed: Feed?, call: CallState, rtc: RtcEngine, modifier: Modifier, note: String?) {
    val label = if (note == null) name else "$name, $note"
    Box(modifier.clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        if (feed != null) {
            CallPicture(call, feed, rtc, Modifier.fillMaxSize())
        } else {
            Avatar(Contact(name, name, avatar = null, photo = photo), 72.dp)
        }
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** Simulação visual: nenhuma chamada é feita. */
@Composable
fun DemoCallScreen(repository: ChatRepository, chatId: String, onEnd: () -> Unit) {
    val contact = repository.chats.value.find { it.contact.id == chatId }?.contact ?: return
    var seconds by rememberSaveable { mutableLongStateOf(0) }
    var muted by rememberSaveable { mutableStateOf(false) }
    var speaker by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            seconds++
        }
    }
    val call = CallState("demo", contact, outgoing = true, Phase.Active, 0, muted = muted, speaker = speaker)
    CallView(call, clock(seconds), ended = false, CallActions({ muted = it }, { speaker = it }, onEnd))
}

private fun clock(seconds: Long) = "%02d:%02d".format(seconds / 60, seconds % 60)

@Composable
private fun CallView(call: CallState, status: String, ended: Boolean, actions: CallActions) {
    val backdrop = rememberBackdrop()
    val ring = if (PhupColors.DarkHeader) Color(0xFF83234F) else PhupColors.Mine.copy(alpha = 0.7f)
    Box(Modifier.fillMaxSize()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .backdropSource(backdrop)
                .background(PhupColors.Header)
                .drawBehind {
                    val center = Offset(size.width / 2, size.height * 0.40f)
                    drawCircle(ring.copy(alpha = ring.alpha * 0.5f), size.width * 0.72f, center)
                    drawCircle(ring, size.width * 0.50f, center)
                }
                .statusBarsPadding(),
        ) {
            Spacer(Modifier.weight(0.6f))
            PageTitle(call.contact.name)
            Text(
                status,
                style = MaterialTheme.typography.titleMedium,
                color = PhupColors.OnHeaderMuted,
                modifier = Modifier.padding(top = 8.dp, bottom = 40.dp),
            )
            Avatar(call.contact, 160.dp)
            Spacer(Modifier.weight(2f))
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(16.dp)
                .fillMaxWidth()
                .liquidGlass(
                    backdrop,
                    cornerRadius = 30.dp,
                    tint = if (PhupColors.DarkHeader) Color(0xFF8A2C58).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.55f),
                    shadow = Color.Black,
                )
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            CallControls(call, ended, actions, overVideo = false)
        }
    }
}

@Composable
private fun CallControls(call: CallState, ended: Boolean, actions: CallActions, overVideo: Boolean) {
    if (call.phase == Phase.Incoming) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CallButton("Recusar", PhupColors.HangUp, Modifier.weight(1f), onClick = actions.onHangUp)
            CallButton("Atender", PhupColors.Answer, Modifier.weight(1f)) { actions.onAnswer(call.video) }
        }
        if (call.video) {
            CallButton("Atender sem câmera", PhupColors.OnHeader.copy(alpha = 0.12f), Modifier.fillMaxWidth(), ink = PhupColors.OnHeader) {
                actions.onAnswer(false)
            }
        }
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
        CallToggle(if (call.camera) PhupIcons.Video else PhupIcons.VideoOff, "Câmera", call.camera, overVideo, actions.onCamera)
        if (call.camera) {
            CallTool(PhupIcons.Flip, "Virar", on = false, overVideo, Modifier.clickable(role = Role.Button, onClickLabel = "Trocar de câmera", onClick = actions.onFlip))
        }
        CallToggle(PhupIcons.MicOff, "Mudo", call.muted, overVideo, actions.onMute)
        CallToggle(PhupIcons.Speaker, "Viva-voz", call.speaker, overVideo, actions.onSpeaker)
    }
    CallButton("Encerrar", PhupColors.HangUp, Modifier.fillMaxWidth(), enabled = !ended, onClick = actions.onHangUp)
}

@Composable
private fun CallButton(label: String, color: Color, modifier: Modifier, enabled: Boolean = true, ink: Color = Color.White, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(CircleShape)
            .background(if (enabled) color else color.copy(alpha = 0.4f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, color = ink)
    }
}

@Composable
private fun CallToggle(icon: ImageVector, label: String, on: Boolean, overVideo: Boolean, onChange: (Boolean) -> Unit) =
    CallTool(icon, label, on, overVideo, Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange))

@Composable
private fun CallTool(icon: ImageVector, label: String, on: Boolean, overVideo: Boolean, action: Modifier) {
    val ink = if (overVideo) Color.White else PhupColors.OnHeader
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = action,
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(
                when {
                    !on -> ink.copy(alpha = if (overVideo) 0.2f else 0.12f)
                    overVideo -> Color.White
                    else -> PhupColors.Action
                },
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (!on) ink else if (overVideo) Color.Black else PhupColors.OnAction)
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
    }
}

/** Com uma chamada em andamento, uma faixa no topo leva de volta a ela. */
@Composable
fun WithCallBar(center: CallCenter, content: @Composable () -> Unit) {
    val call by center.state.collectAsStateWithLifecycle()
    val current = call?.takeIf { it.live }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        if (current != null) {
            Text(
                "Em chamada ${if (current.group) "em" else "com"} ${current.contact.name}. Toque para voltar.",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PhupColors.Answer)
                    .clickable(role = Role.Button) { context.startActivity(CallActivity.show(context)) }
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        Box(Modifier.weight(1f).then(if (current != null) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) { content() }
    }
}
