package br.com.kobbo.phup.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.GifSearch
import br.com.kobbo.phup.data.MediaFile
import br.com.kobbo.phup.data.RemoteGif
import br.com.kobbo.phup.media.MovingPicture
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException

private val Tabs = listOf("Emojis", "Stickers", "GIFs")

/** Ocupa o lugar do teclado. */
@Composable
fun FunPanel(
    repository: ChatRepository,
    height: Dp,
    onEmoji: (String) -> Unit,
    onErase: () -> Unit,
    onSend: (FileDraft) -> Unit,
    onGif: (RemoteGif) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    // Fechar o teclado encerra a busca, e o painel volta ao tamanho dele.
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    val typing by rememberUpdatedState(WindowInsets.ime.getBottom(density) > 0)
    LaunchedEffect(searching) {
        if (!searching) return@LaunchedEffect
        withTimeoutOrNull(2_000) { snapshotFlow { typing }.first { it } }
        snapshotFlow { typing }.first { !it }
        focus.clearFocus()
    }
    // Com o teclado aberto para a busca, sobra pouco espaço para a conversa.
    Column(
        Modifier
            .fillMaxWidth()
            .height(if (searching) 236.dp else height)
            .shadow(4.dp, RoundedCornerShape(22.dp))
            .background(Color.White, RoundedCornerShape(22.dp))
            .padding(top = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tabs.forEachIndexed { index, name ->
                Text(
                    name,
                    Modifier
                        .clip(CircleShape)
                        .background(if (tab == index) PhupColors.Action else Color.Transparent)
                        .clickable(role = Role.Tab) {
                            focus.clearFocus()
                            tab = index
                            searching = false
                        }
                        .semantics { selected = tab == index }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (tab == index) PhupColors.OnAction else PhupColors.Muted,
                )
            }
            Box(Modifier.weight(1f))
            if (tab == 0) RoundButton(PhupIcons.Erase, "Apagar letra", onErase, tint = PhupColors.Muted)
        }
        when (tab) {
            0 -> EmojiGrid(Modifier.weight(1f), { searching = it }, onEmoji)
            1 -> StickerGrid(repository, Modifier.weight(1f), onSend)
            else -> GifGrid(repository, Modifier.weight(1f), { searching = it }, onSend, onGif)
        }
    }
}

@Composable
private fun GifGrid(
    repository: ChatRepository,
    modifier: Modifier,
    onSearching: (Boolean) -> Unit,
    onSend: (FileDraft) -> Unit,
    onGif: (RemoteGif) -> Unit,
) {
    var search by remember { mutableStateOf<GifSearch?>(null) }
    var ready by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var gifs by remember { mutableStateOf(emptyList<RemoteGif>()) }
    var page by remember { mutableIntStateOf(1) }
    var more by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val state = rememberLazyStaggeredGridState()
    LaunchedEffect(attempt) {
        try {
            search = repository.gifSearch()
            failed = false
            ready = true
        } catch (_: IOException) {
            failed = true
        }
    }
    LaunchedEffect(search, query) {
        val source = search ?: return@LaunchedEffect
        delay(if (query.isEmpty()) 0 else 400) // espera a pessoa terminar de escrever
        page = 1
        try {
            val found = source.find(query, 1)
            gifs = found.gifs
            more = found.more
            failed = false
            state.scrollToItem(0)
        } catch (_: IOException) {
            failed = true
        }
    }
    val nearEnd by remember { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= gifs.size - 6 } }
    LaunchedEffect(nearEnd, gifs.size) {
        val source = search ?: return@LaunchedEffect
        if (!nearEnd || !more) return@LaunchedEffect
        try {
            val next = source.find(query, page + 1)
            page++
            more = next.more
            gifs = (gifs + next.gifs).distinctBy { it.url }
        } catch (_: IOException) {
            more = false
        }
    }
    val pickGif = rememberPickGif(onSend)
    Column(modifier) {
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // O texto do campo é uma exigência do Klipy.
            if (search != null) PanelSearch(query, "Search KLIPY", { query = it }, onSearching, Modifier.weight(1f)) else Box(Modifier.weight(1f))
            RoundButton(PhupIcons.Gallery, "GIF da galeria", pickGif, background = PhupColors.Soft, tint = PhupColors.Accent)
        }
        when {
            failed -> PanelNotice("Sem conexão com a busca de GIFs.", "Tentar de novo") { attempt++; query = query.trim() }
            ready && search == null -> PanelNotice("Escolha um GIF da galeria, ou envie pelo teclado do celular.", null) {}
            gifs.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (query.isEmpty() || !ready) CircularProgressIndicator(color = PhupColors.Accent) else Text("Nenhum GIF encontrado", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
            }
            else -> LazyVerticalStaggeredGrid(
                StaggeredGridCells.Adaptive(110.dp), Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp), state,
                verticalItemSpacing = 6.dp, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(gifs, key = { it.url }) { gif ->
                    MovingPicture(
                        gif.preview, "GIF",
                        Modifier.fillMaxWidth().aspectRatio(gif.aspect.coerceIn(0.5f, 2.5f)).clip(RoundedCornerShape(12.dp)).background(PhupColors.Soft)
                            .clickable(role = Role.Button) { onGif(gif) },
                        crop = true,
                    )
                }
            }
        }
    }
}

@Composable
fun PanelNotice(text: String, action: String?, onClick: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted, textAlign = TextAlign.Center)
        if (action != null) TextButton(onClick) { Text(action) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StickerContent(content: Content.Sticker, onOptions: (() -> Unit)?) {
    Box(
        Modifier.size(148.dp).combinedClickable(
            interactionSource = null, indication = null, onLongClickLabel = "Opções", onLongClick = onOptions,
        ) { onOptions?.invoke() },
        contentAlignment = Alignment.Center,
    ) { MovingFile(content.file, "Sticker", crop = false) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GifContent(content: Content.Gif, onOptions: (() -> Unit)?) {
    Box(
        Modifier.width(216.dp).aspectRatio(content.aspect.coerceIn(0.6f, 2.2f)).clip(RoundedCornerShape(14.dp)).background(PhupColors.Note).combinedClickable(
            interactionSource = null, indication = null, onLongClickLabel = "Opções", onLongClick = onOptions,
        ) {},
        contentAlignment = Alignment.Center,
    ) { MovingFile(content.file, "GIF", crop = true) }
}

@Composable
private fun MovingFile(file: MediaFile, name: String, crop: Boolean) {
    var broken by remember(file) { mutableStateOf(false) }
    val source = (file as? MediaFile.Ready)?.path ?: (file as? MediaFile.Remote)?.url
    when {
        source != null && !broken -> MovingPicture(source, name, Modifier.fillMaxSize(), crop) { broken = !it }
        source != null || file == MediaFile.Gone -> Text("$name não disponível", style = MaterialTheme.typography.bodyMedium, color = PhupColors.OnNote)
        else -> CircularProgressIndicator(color = PhupColors.Accent)
    }
}

/** Os stickers do app e os da pessoa, prontos para enviar. */
@Composable
expect fun StickerGrid(repository: ChatRepository, modifier: Modifier, onSend: (FileDraft) -> Unit)
