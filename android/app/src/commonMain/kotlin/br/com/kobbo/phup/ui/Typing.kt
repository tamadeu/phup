package br.com.kobbo.phup.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/** Três pontos que sobem um depois do outro. */
@Composable
private fun TypingDots(dot: Dp, color: Color, modifier: Modifier = Modifier) {
    val time by rememberInfiniteTransition(label = "digitando").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_200, easing = LinearEasing)),
        label = "pontos",
    )
    // Só o desenho muda a cada quadro, sem refazer a tela.
    Canvas(modifier.size(width = dot * 5, height = dot * 2)) {
        val radius = dot.toPx() / 2
        repeat(3) { index ->
            val phase = (time - index * 0.16f).mod(1f)
            val rise = max(0f, sin(phase * 2 * PI.toFloat()))
            drawCircle(
                color.copy(alpha = 0.45f + 0.55f * rise),
                radius,
                Offset(radius * (1 + 4 * index), size.height - radius - (size.height - 2 * radius) * rise),
            )
        }
    }
}

/** "digitando" com os pontos no fim, para o topo da conversa e a lista. */
@Composable
fun TypingLabel(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier.clearAndSetSemantics { contentDescription = text },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        TypingDots(3.5.dp, color, Modifier.padding(top = 3.dp))
    }
}

/** O balão no fim da conversa. */
@Composable
fun TypingBubble(visible: Boolean) {
    AnimatedVisibility(visible, enter = fadeIn() + expandVertically(expandFrom = Alignment.Top), exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top)) {
        Box(
            Modifier
                .clip(TheirShape)
                .background(Color.White)
                .padding(horizontal = 14.dp, vertical = 11.dp)
                // O topo da conversa já diz quem está digitando.
                .clearAndSetSemantics {},
        ) { TypingDots(7.dp, PhupColors.Accent) }
    }
}
