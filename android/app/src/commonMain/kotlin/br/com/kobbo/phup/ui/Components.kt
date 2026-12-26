package br.com.kobbo.phup.ui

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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.media.rememberPhoto
import org.jetbrains.compose.resources.painterResource

/** Os balões da conversa: o canto menor aponta para quem falou. */
val MineShape = RoundedCornerShape(17.dp, 17.dp, 5.dp, 17.dp)
val TheirShape = RoundedCornerShape(17.dp, 17.dp, 17.dp, 5.dp)

val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

@Composable
fun Avatar(
    contact: Contact,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = if (contact.isGroup) RoundedCornerShape(size / 3) else CircleShape,
) {
    if (contact.photo != null) {
        val photo by rememberPhoto(contact.photo, 320)
        photo?.let {
            Image(it, contentDescription = null, modifier.size(size).clip(shape), contentScale = ContentScale.Crop)
            return
        }
    }
    if (contact.avatar == null) {
        Initials(contact.name, size, modifier, shape)
        return
    }
    Image(
        painter = painterResource(contact.avatar),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.size(size).clip(shape),
    )
}

private val DarkText = Color(0xFF1F1420)
private val InitialsColors = listOf(
    Color(0xFFFFB627) to DarkText,
    Color(0xFF8FC9D9) to DarkText,
    Color(0xFFF3A6B8) to DarkText,
    Color(0xFFD9CBEF) to DarkText,
    Color(0xFF2F6F7E) to Color.White,
    Color(0xFFC2185B) to Color.White,
)

@Composable
fun Initials(name: String, size: Dp, modifier: Modifier = Modifier, shape: Shape = CircleShape) {
    val plain = name.substringBefore(" (").removePrefix("@")
    val words = plain.split(' ').filter { it.isNotBlank() }
    val letters = listOfNotNull(words.firstOrNull(), words.drop(1).lastOrNull())
        .joinToString("") { if (it[0].isHighSurrogate()) it.take(2) else it.take(1) }
    val (background, color) = InitialsColors[plain.hashCode().mod(InitialsColors.size)]
    Box(modifier.size(size).clip(shape).background(background), contentAlignment = Alignment.Center) {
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
    size: Dp = 40.dp,
    background: Color = Color.Transparent,
    tint: Color = PhupColors.HeaderIcon,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size((size * 0.52f).coerceAtMost(24.dp)))
    }
}

val CardShape = RoundedCornerShape(20.dp)

/** Título e conteúdo sobre o mesmo fundo; as listas ficam em cartões brancos. */
@Composable
fun TabPage(header: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(PhupColors.Header)) {
        Box(Modifier.statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp)) { header() }
        content()
    }
}

@Composable
fun PageTitle(text: String) {
    Text(text, style = MaterialTheme.typography.headlineLarge, color = PhupColors.OnHeader)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = PhupColors.OnHeader,
        modifier = modifier.padding(start = 8.dp, top = 2.dp, bottom = 5.dp),
    )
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
    dots: Set<Tab> = emptySet(),
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        BoxWithConstraints(
            Modifier.weight(1f).height(54.dp).liquidGlass(backdrop, cornerRadius = 27.dp, tint = Color.White.copy(alpha = if (PhupColors.DarkHeader) 0.88f else 0.62f)).padding(4.dp),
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
                            listOf(PhupColors.Accent.copy(alpha = 0.20f), PhupColors.Accent.copy(alpha = 0.11f)),
                        ),
                    ),
            )
            Row(Modifier.fillMaxSize().selectableGroup()) {
                Tab.entries.forEach { tab ->
                    TabItem(tab, tab == selected, tab in dots, { onSelect(tab) }, Modifier.width(tabWidth))
                }
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(54.dp)
                .liquidGlass(
                    backdrop,
                    cornerRadius = 27.dp,
                    tint = PhupColors.Action.copy(alpha = 0.86f),
                    glow = PhupColors.Action.copy(alpha = 0.22f),
                    shadow = PhupColors.Ink,
                )
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onAction),
        ) {
            Icon(PhupIcons.Plus, contentDescription = selected.action, tint = PhupColors.OnAction, modifier = Modifier.size(23.dp))
        }
    }
}

@Composable
private fun TabItem(tab: Tab, selected: Boolean, dot: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val color = if (selected) PhupColors.Accent else PhupColors.Ink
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
        Box {
            Icon(
                if (selected) tab.selectedIcon else tab.icon,
                contentDescription = if (dot) "Há novidades" else null,
                tint = color,
                modifier = Modifier.size(20.dp),
            )
            if (dot) Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-1).dp).size(8.dp).clip(CircleShape).background(PhupColors.Badge))
        }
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
