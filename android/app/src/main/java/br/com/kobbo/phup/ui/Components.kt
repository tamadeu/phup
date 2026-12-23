package br.com.kobbo.phup.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.Contact

val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

fun Context.notReady() = Toast.makeText(this, "Ainda não disponível nesta versão", Toast.LENGTH_SHORT).show()

@Composable
fun Avatar(contact: Contact, size: Dp, modifier: Modifier = Modifier) {
    val shape = if (contact.isGroup) RoundedCornerShape(size / 3) else CircleShape
    if (contact.avatar == null) {
        Initials(contact.name, size, modifier)
        return
    }
    Image(
        painter = painterResource(contact.avatar),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.size(size).clip(shape),
    )
}

private val InitialsColors = listOf(
    PhupColors.Mango to PhupColors.Ink,
    Color(0xFF8FC9D9) to PhupColors.Ink,
    Color(0xFFF3A6B8) to PhupColors.Ink,
    Color(0xFFD9CBEF) to PhupColors.Ink,
    Color(0xFF2F6F7E) to Color.White,
    PhupColors.Magenta to Color.White,
)

@Composable
fun Initials(name: String, size: Dp, modifier: Modifier = Modifier) {
    val words = name.substringBefore(" (").split(' ').filter { it.isNotBlank() }
    val letters = listOfNotNull(words.firstOrNull(), words.drop(1).lastOrNull())
        .joinToString("") { it.substring(0, it.offsetByCodePoints(0, 1)) }
    val (background, color) = InitialsColors[name.hashCode().mod(InitialsColors.size)]
    Box(modifier.size(size).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        val fontSize = with(LocalDensity.current) { (size * 0.36f).toSp() }
        Text(letters.uppercase(), fontFamily = Gabarito, fontWeight = FontWeight.Bold, fontSize = fontSize, color = color)
    }
}

@Composable
fun RoundButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    background: Color = Color.Transparent,
    tint: Color = Color.White,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Icon(icon, contentDescription = label, tint = tint)
    }
}

/** Cabeçalho vinho com a folha branca arredondada por cima. */
@Composable
fun TabPage(header: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(PhupColors.Wine)) {
        Box(Modifier.statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp)) { header() }
        Box(Modifier.fillMaxSize().clip(SheetShape).background(Color.White)) { content() }
    }
}

@Composable
fun PageTitle(text: String) {
    Text(text, style = MaterialTheme.typography.headlineLarge, color = Color.White)
}

enum class Tab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector, val action: String) {
    Chats("Conversas", PhupIcons.Chat, PhupIcons.ChatFilled, "Nova conversa"),
    Moments("Momentos", PhupIcons.Moments, PhupIcons.Moments, "Novo momento"),
    Calls("Chamadas", PhupIcons.Phone, PhupIcons.PhoneFilled, "Nova chamada"),
    You("Você", PhupIcons.Person, PhupIcons.PersonFilled, "Adicionar conta"),
}

@Composable
fun GlassTabBar(
    backdrop: Backdrop,
    selected: Tab,
    onSelect: (Tab) -> Unit,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        BoxWithConstraints(
            Modifier.weight(1f).height(66.dp).liquidGlass(backdrop, cornerRadius = 33.dp).padding(5.dp),
        ) {
            val tabWidth = maxWidth / Tab.entries.size
            val bubble by animateDpAsState(
                targetValue = tabWidth * selected.ordinal,
                animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
                label = "bolha",
            )
            Box(
                Modifier
                    .offset(x = bubble)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(PhupColors.Magenta.copy(alpha = 0.24f), PhupColors.Magenta.copy(alpha = 0.12f)),
                        ),
                    ),
            )
            Row(Modifier.fillMaxSize().selectableGroup()) {
                Tab.entries.forEach { tab ->
                    TabItem(tab, tab == selected, { onSelect(tab) }, Modifier.width(tabWidth))
                }
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(66.dp)
                .liquidGlass(
                    backdrop,
                    cornerRadius = 33.dp,
                    tint = PhupColors.Mango.copy(alpha = 0.74f),
                    glow = Color(0xFFD66E00).copy(alpha = 0.22f),
                    shadow = Color(0xFF8A4B00),
                )
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onAction),
        ) {
            Icon(PhupIcons.Plus, contentDescription = selected.action, tint = PhupColors.Ink, modifier = Modifier.size(28.dp))
        }
    }
}

@Composable
private fun TabItem(tab: Tab, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val color = if (selected) PhupColors.Wine else Color(0xFF4A2A39)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxHeight()
            .selectable(
                selected = selected,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
    ) {
        Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = null, tint = color)
        Text(
            tab.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}
