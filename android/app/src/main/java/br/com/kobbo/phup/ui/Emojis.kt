package br.com.kobbo.phup.ui

import android.content.Context
import android.graphics.Paint
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.edit
import br.com.kobbo.phup.data.ApiJson
import java.text.BreakIterator
import java.text.Normalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Um emoji, as palavras que o encontram e, se houver, as cinco cores de pele. */
@Serializable
class EmojiItem(@SerialName("e") val emoji: String, @SerialName("w") val words: String, @SerialName("s") val skins: List<String> = emptyList())

@Serializable
class EmojiGroup(val name: String, val items: List<EmojiItem>)

private fun plain(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }

private val TabIcons = listOf("😀", "👋", "🐻", "🍔", "🚗", "⚽", "💡", "❤️", "🏁")

/** Os emojis que este aparelho sabe desenhar, com nomes em português. */
object Emojis {
    private var loaded: List<EmojiGroup>? = null
    private var known = emptySet<String>()
    private val turn = Mutex()

    suspend fun load(context: Context): List<EmojiGroup> = turn.withLock {
        loaded ?: withContext(Dispatchers.Default) {
            val paint = Paint()
            val text = context.assets.open("emojis.json").use { it.readBytes() }.decodeToString()
            ApiJson.decodeFromString<List<EmojiGroup>>(text).map { group -> EmojiGroup(group.name, group.items.filter { paint.hasGlyph(it.emoji) }) }
        }.also { groups ->
            loaded = groups
            known = groups.flatMap { group -> group.items.flatMap { it.skins + it.emoji } }.map(::bare).toSet()
        }
    }

    private fun bare(emoji: String) = emoji.replace("\uFE0F", "")

    fun find(groups: List<EmojiGroup>, query: String): List<EmojiItem> {
        val terms = plain(query).split(' ').filter { it.isNotEmpty() }
        return groups.flatMap { it.items }.filter { item ->
            val words = plain(item.words).split(' ')
            terms.all { term -> words.any { it.startsWith(term) } }
        }
    }

    /** Quantos são, se o texto só tem emojis; senão, zero. Só vale depois de [load]. */
    fun countOnly(text: String): Int {
        if (text.length > 60) return 0
        val parts = pieces(text.filterNot { it.isWhitespace() })
        return if (parts.isNotEmpty() && parts.all { bare(it) in known }) parts.size else 0
    }

    /** O texto separado como a pessoa o vê: um emoji pode ocupar várias letras. */
    fun pieces(text: String): List<String> {
        val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
        return buildList {
            var start = breaks.first()
            while (true) {
                val end = breaks.next()
                if (end == BreakIterator.DONE) break
                add(text.substring(start, end))
                start = end
            }
        }
    }

    private fun preferences(context: Context) = context.getSharedPreferences("emojis", Context.MODE_PRIVATE)

    fun recent(context: Context) = preferences(context).getString("recentes", "").orEmpty().split(' ').filter { it.isNotEmpty() }

    fun use(context: Context, emoji: String) =
        preferences(context).edit { putString("recentes", (listOf(emoji) + (recent(context) - emoji)).take(24).joinToString(" ")) }
}

@Composable
fun rememberEmojis(): List<EmojiGroup> {
    val context = LocalContext.current.applicationContext
    return produceState(emptyList<EmojiGroup>()) { value = Emojis.load(context) }.value
}

@Composable
fun PanelSearch(query: String, hint: String, onChange: (String) -> Unit, onFocus: (Boolean) -> Unit = {}, modifier: Modifier = Modifier) {
    BasicTextField(
        value = query,
        onValueChange = { onChange(it.take(100)) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = PhupColors.Ink),
        cursorBrush = SolidColor(PhupColors.Accent),
        modifier = modifier.fillMaxWidth().onFocusChanged { onFocus(it.isFocused) }.semantics { contentDescription = hint },
    ) { field ->
        Row(
            Modifier.height(40.dp).clip(CircleShape).background(PhupColors.Soft).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PhupIcons.Search, contentDescription = null, tint = PhupColors.Muted, modifier = Modifier.size(17.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
                field()
            }
            if (query.isNotEmpty()) RoundButton(PhupIcons.Close, "Limpar busca", { onChange("") }, size = 32.dp, tint = PhupColors.Muted)
        }
    }
}

/** Todos os emojis, com busca. Segurar mostra as cores de pele. */
@Composable
fun EmojiGrid(modifier: Modifier = Modifier, onSearching: (Boolean) -> Unit = {}, onPick: (String) -> Unit) {
    val context = LocalContext.current
    val groups = rememberEmojis()
    val state = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    // Muda só ao abrir de novo, para nada pular debaixo do dedo.
    val recent = remember { Emojis.recent(context) }
    val found = remember(query, groups) { if (query.isBlank()) null else Emojis.find(groups, query) }
    val pick = { emoji: String ->
        Emojis.use(context, emoji)
        onPick(emoji)
    }
    val first = if (recent.isEmpty()) 0 else recent.size + 1
    val starts = remember(groups, first) { groups.runningFold(first) { at, group -> at + group.items.size + 1 } }
    Column(modifier) {
        PanelSearch(query, "Buscar emoji", { query = it }, onSearching, Modifier.padding(horizontal = 12.dp))
        if (found == null) {
            val current by remember(starts) { derivedStateOf { starts.indexOfLast { it <= state.firstVisibleItemIndex }.coerceIn(0, TabIcons.lastIndex) } }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                groups.forEachIndexed { index, group ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (index == current) PhupColors.Soft else Color.Transparent)
                            .clickable(role = Role.Tab) { scope.launch { state.scrollToItem(starts[index]) } }
                            .semantics {
                                contentDescription = group.name
                                selected = index == current
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text(TabIcons[index], fontSize = 17.sp) }
                }
            }
        }
        if (found != null && found.isEmpty()) {
            Text("Nenhum emoji com esse nome", Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
        }
        LazyVerticalGrid(GridCells.Adaptive(44.dp), Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp), state) {
            if (found != null) {
                items(found) { EmojiCell(it, pick) }
                return@LazyVerticalGrid
            }
            if (recent.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { GridTitle("Recentes") }
                items(recent) { EmojiCell(EmojiItem(it, "recente $it"), pick) }
            }
            groups.forEach { group ->
                item(span = { GridItemSpan(maxLineSpan) }) { GridTitle(group.name) }
                items(group.items) { EmojiCell(it, pick) }
            }
        }
    }
}

@Composable
fun GridTitle(text: String) = Text(
    text,
    Modifier.padding(start = 6.dp, top = 8.dp, bottom = 4.dp),
    style = MaterialTheme.typography.labelMedium,
    fontWeight = FontWeight.Bold,
    color = PhupColors.Muted,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EmojiCell(item: EmojiItem, onPick: (String) -> Unit) {
    var choosing by remember(item) { mutableStateOf(false) }
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = if (item.skins.isEmpty()) null else "Cores de pele",
                onLongClick = if (item.skins.isEmpty()) null else ({ choosing = true }),
            ) { onPick(item.emoji) },
        contentAlignment = Alignment.Center,
    ) {
        Text(item.emoji, fontSize = 25.sp)
        if (choosing) {
            // Com foco, o leitor de tela entra na lista e o botão voltar a fecha.
            Popup(Alignment.TopCenter, onDismissRequest = { choosing = false }, properties = PopupProperties(focusable = true)) {
                Row(Modifier.padding(6.dp).shadow(6.dp, CircleShape).background(Color.White, CircleShape).padding(horizontal = 6.dp)) {
                    (listOf(item.emoji) + item.skins).forEach { emoji ->
                        Box(
                            Modifier.size(46.dp).clip(CircleShape).clickable(role = Role.Button) {
                                choosing = false
                                onPick(emoji)
                            },
                            contentAlignment = Alignment.Center,
                        ) { Text(emoji, fontSize = 25.sp) }
                    }
                }
            }
        }
    }
}
