package br.com.kobbo.phup.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.Chat
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.Message
import br.com.kobbo.phup.data.Place
import br.com.kobbo.phup.data.Profile
import br.com.kobbo.phup.data.clockTime
import br.com.kobbo.phup.data.nowMillis
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val MINUTE = 60_000L

/** A hora atual, renovada de tempos em tempos para os textos não envelhecerem. */
@Composable
fun rememberNow(): Long {
    val now by produceState(nowMillis()) {
        while (true) {
            delay(5_000)
            value = nowMillis()
        }
    }
    return now
}

fun Content.Location.status(now: Long): String {
    val age = (now - place.at).coerceAtLeast(0) / MINUTE
    val seen = when {
        age < 1 -> "agora mesmo"
        age < 60 -> "há $age min"
        else -> "às ${clockTime(place.at)}"
    }
    return when {
        !shared -> if (place.accuracy > 0) "Margem de ${place.accuracy.roundToInt()} m" else ""
        isLive(now) -> "${seen.replaceFirstChar { it.uppercase() }} · até ${clockTime(until)}"
        else -> "Encerrada"
    }
}

/** Quem aparece no mapa por uma mensagem. */
fun Chat.contactOf(message: Message, me: Profile): Contact = when {
    message.mine -> Contact("eu", me.name, me.avatar, photo = me.photo)
    message.author != null -> Contact(message.author, message.author, avatar = null, photo = group?.members?.find { it.name == message.author }?.photo)
    else -> contact
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LocationContent(
    content: Content.Location,
    mine: Boolean,
    person: Contact,
    onOptions: (() -> Unit)?,
    onOpen: () -> Unit,
    onStop: () -> Unit,
) {
    val now = rememberNow()
    val live = content.isLive(now)
    Column(
        Modifier.width(232.dp).combinedClickable(
            interactionSource = null, indication = null, role = Role.Button,
            onClickLabel = "Ver no mapa", onLongClickLabel = "Opções", onLongClick = onOptions, onClick = onOpen,
        ),
    ) {
        MapPicture(content.place, person.takeIf { content.shared }, Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(14.dp)))
        Column(Modifier.padding(start = 7.dp, end = 7.dp, top = 6.dp)) {
            Text(
                if (content.shared) "Localização em tempo real" else "Localização",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (mine) PhupColors.OnMine else PhupColors.Ink,
            )
            content.status(now).takeIf { it.isNotEmpty() }?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = if (mine) PhupColors.MineMuted else PhupColors.Muted)
            }
        }
        if (mine && live) {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onStop).heightIn(min = 40.dp),
                contentAlignment = Alignment.Center,
            ) { Text("Parar de mostrar", style = MaterialTheme.typography.labelLarge, color = PhupColors.MineAccent) }
        }
    }
}

/** Lembra, acima do campo de mensagem, que a pessoa está aparecendo para os outros. */
@Composable
fun SharingPill(until: Long, onStop: () -> Unit) {
    if (rememberNow() >= until) return
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(start = 14.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PhupIcons.Pin, contentDescription = null, tint = PhupColors.Accent, modifier = Modifier.size(18.dp))
        Text(
            "Mostrando onde você está até ${clockTime(until)}",
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        TextButton(onStop) { Text("Parar") }
    }
}

@Composable
expect fun LocationSheet(to: Contact, onDismiss: () -> Unit, onSend: (Place, liveFor: Long?) -> Unit)

@Composable
expect fun MapScreen(repository: ChatRepository, chatId: String, messageId: String, onBack: () -> Unit)

/** Uma imagem parada do mapa, com [person] ou um alfinete no lugar exato. Sem rede, só o marcador aparece. */
@Composable
expect fun MapPicture(place: Place, person: Contact?, modifier: Modifier = Modifier)

@Composable
fun MapMarker(person: Contact?, modifier: Modifier = Modifier) {
    if (person != null) {
        Box(modifier.shadow(4.dp, CircleShape).background(Color.White, CircleShape).padding(3.dp)) { Avatar(person, 34.dp) }
    } else {
        // A ponta do alfinete, e não o meio dele, é que marca o lugar.
        Box(
            modifier.offset(y = (-4).dp).shadow(4.dp, CircleShape).background(Color.White, CircleShape).padding(6.dp),
        ) { Icon(PhupIcons.Pin, contentDescription = null, tint = PhupColors.Accent, modifier = Modifier.size(22.dp)) }
    }
}
