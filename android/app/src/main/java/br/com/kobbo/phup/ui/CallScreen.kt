package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.call.CallActivity
import br.com.kobbo.phup.call.CallCenter
import br.com.kobbo.phup.call.Phase
import br.com.kobbo.phup.call.status
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import kotlinx.coroutines.delay

@Composable
fun CallScreen(center: CallCenter, onAnswer: () -> Unit) {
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
    CallView(
        contact = call.contact,
        status = if (call.phase == Phase.Active) clock(seconds) else call.status(),
        incoming = call.phase == Phase.Incoming,
        ended = state?.live != true,
        muted = call.muted,
        speaker = call.speaker,
        onMute = center::mute,
        onSpeaker = center::speaker,
        onAnswer = onAnswer,
        onHangUp = { center.hangUp() },
    )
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
    CallView(contact, clock(seconds), incoming = false, ended = false, muted, speaker, { muted = it }, { speaker = it }, {}, onEnd)
}

private fun clock(seconds: Long) = "%02d:%02d".format(seconds / 60, seconds % 60)

@Composable
private fun CallView(
    contact: Contact,
    status: String,
    incoming: Boolean,
    ended: Boolean,
    muted: Boolean,
    speaker: Boolean,
    onMute: (Boolean) -> Unit,
    onSpeaker: (Boolean) -> Unit,
    onAnswer: () -> Unit,
    onHangUp: () -> Unit,
) {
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
            PageTitle(contact.name)
            Text(
                status,
                style = MaterialTheme.typography.titleMedium,
                color = PhupColors.OnHeaderMuted,
                modifier = Modifier.padding(top = 8.dp, bottom = 40.dp),
            )
            Avatar(contact, 160.dp)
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
            if (incoming) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CallButton("Recusar", PhupColors.HangUp, Modifier.weight(1f), onClick = onHangUp)
                    CallButton("Atender", PhupColors.Answer, Modifier.weight(1f), onClick = onAnswer)
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    CallToggle(PhupIcons.MicOff, "Mudo", muted, onMute)
                    CallToggle(PhupIcons.Speaker, "Viva-voz", speaker, onSpeaker)
                }
                CallButton("Encerrar", PhupColors.HangUp, Modifier.fillMaxWidth(), enabled = !ended, onClick = onHangUp)
            }
        }
    }
}

@Composable
private fun CallButton(label: String, color: Color, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(CircleShape)
            .background(if (enabled) color else color.copy(alpha = 0.4f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, color = Color.White)
    }
}

@Composable
private fun CallToggle(icon: ImageVector, label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange),
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(if (on) PhupColors.Action else PhupColors.OnHeader.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (on) PhupColors.OnAction else PhupColors.OnHeader)
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = PhupColors.OnHeader)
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
                "Em chamada com ${current.contact.name}. Toque para voltar.",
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
