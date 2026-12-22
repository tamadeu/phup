package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.ChatRepository
import kotlinx.coroutines.delay

/** Simulação visual: nenhuma chamada é feita. */
@Composable
fun CallScreen(repository: ChatRepository, chatId: String, onEnd: () -> Unit) {
    val contact = repository.chats.value.find { it.contact.id == chatId }?.contact ?: return
    val backdrop = rememberBackdrop()
    var seconds by rememberSaveable { mutableIntStateOf(0) }
    var muted by rememberSaveable { mutableStateOf(false) }
    var video by rememberSaveable { mutableStateOf(false) }
    var speaker by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            seconds++
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .backdropSource(backdrop)
                .background(PhupColors.Wine)
                .drawBehind {
                    val center = Offset(size.width / 2, size.height * 0.40f)
                    drawCircle(Color(0xFF6B1840), size.width * 0.72f, center)
                    drawCircle(Color(0xFF83234F), size.width * 0.50f, center)
                }
                .statusBarsPadding(),
        ) {
            Spacer(Modifier.weight(0.6f))
            PageTitle(contact.name)
            Text(
                "%02d:%02d".format(seconds / 60, seconds % 60),
                style = MaterialTheme.typography.titleMedium,
                color = PhupColors.OnWineMuted,
                modifier = Modifier.padding(top = 8.dp, bottom = 40.dp),
            )
            Avatar(contact, 200.dp)
            Spacer(Modifier.weight(2f))
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(16.dp)
                .fillMaxWidth()
                .liquidGlass(
                    backdrop,
                    cornerRadius = 40.dp,
                    tint = Color(0xFF8A2C58).copy(alpha = 0.55f),
                    shadow = Color.Black,
                )
                .padding(horizontal = 18.dp, vertical = 22.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                CallToggle(PhupIcons.MicOff, "Mudo", muted) { muted = it }
                CallToggle(PhupIcons.Video, "Vídeo", video) { video = it }
                CallToggle(PhupIcons.Speaker, "Viva-voz", speaker) { speaker = it }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .clip(CircleShape)
                    .background(PhupColors.HangUp)
                    .clickable(role = Role.Button, onClick = onEnd),
            ) {
                Text("Encerrar", style = MaterialTheme.typography.titleMedium, color = Color.White)
            }
        }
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
            Modifier.size(66.dp).clip(CircleShape).background(if (on) PhupColors.Mango else Color.White.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (on) PhupColors.Ink else Color.White)
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White)
    }
}
