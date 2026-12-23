package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.kobbo.phup.data.Reaction

val QUICK_EMOJIS = listOf("❤️", "😂", "👍", "😮", "😢", "🙏")
private val MORE_EMOJIS = listOf(
    "😀", "😅", "🤣", "😊", "😍", "😘", "😎", "🤔", "😏", "🙄", "😴", "😭",
    "😡", "🤯", "🥳", "🤩", "😱", "🤗", "🤦", "🤷", "👏", "🙌", "👎", "👌",
    "💪", "🤝", "👀", "🔥", "🎉", "✨", "💯", "✅", "❌", "💔", "💙", "🌹",
)

@Composable
private fun Emoji(emoji: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (selected) PhupColors.Note else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(emoji, fontSize = 24.sp) }
}

/** Seis emojis à mão, e os outros a um toque. Tocar no que já está escolhido o tira. */
@Composable
fun EmojiPicker(current: String?, onPick: (String?) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    val rows = if (all) (QUICK_EMOJIS + MORE_EMOJIS).chunked(7) else listOf(QUICK_EMOJIS)
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                row.forEach { emoji -> Emoji(emoji, emoji == current) { onPick(emoji.takeIf { it != current }) } }
                if (!all) RoundButton(PhupIcons.Plus, "Mais emojis", { all = true }, size = 44.dp, background = PhupColors.Soft, tint = PhupColors.Accent)
            }
        }
    }
}

/** As reações embaixo do balão, somando as iguais. */
@Composable
fun ReactionPill(reactions: List<Reaction>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val mine = reactions.any { it.mine }
    Row(
        modifier
            .clip(CircleShape)
            .background(Color.White)
            .border(1.dp, if (mine) PhupColors.Accent.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.10f), CircleShape)
            .clickable(onClickLabel = "Ver reações", onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        reactions.groupBy { it.emoji }.entries.sortedByDescending { it.value.size }.take(4).forEach { Text(it.key, fontSize = 14.sp) }
        if (reactions.size > 1) Text("${reactions.size}", style = MaterialTheme.typography.labelMedium, color = PhupColors.Muted)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReactionsSheet(reactions: List<Reaction>, onDismiss: () -> Unit, onRemove: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Text("Reações", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            reactions.sortedByDescending { it.mine }.forEach { reaction ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = reaction.mine, onClick = onRemove)
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(reaction.emoji, fontSize = 24.sp)
                    Column {
                        Text(reaction.name, style = MaterialTheme.typography.titleMedium)
                        if (reaction.mine) Text("Toque para remover", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
                    }
                }
            }
        }
    }
}
