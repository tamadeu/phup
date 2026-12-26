package br.com.kobbo.phup.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.Chat
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.Message
import br.com.kobbo.phup.data.Place
import br.com.kobbo.phup.data.Profile
import br.com.kobbo.phup.location.Locator
import br.com.kobbo.phup.location.hourOf
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

private const val MINUTE = 60_000L
private val Times = listOf("15 minutos" to 15 * MINUTE, "1 hora" to 60 * MINUTE, "8 horas" to 480 * MINUTE)

/** Escolhe entre mandar o lugar de agora e aparecer em tempo real. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
actual fun LocationSheet(to: Contact, onDismiss: () -> Unit, onSend: (Place, liveFor: Long?) -> Unit) {
    val context = LocalContext.current
    val locator = remember { Locator(context) }
    var checks by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ } // a pessoa pode voltar das configurações
    val allowed = remember(checks) { locator.allowed }
    val enabled = remember(checks) { locator.enabled }
    val permission = rememberLauncherForActivityResult(RequestMultiplePermissions()) { checks++ }
    val ask = { permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
    val place by produceState<Place?>(null, allowed, enabled) {
        if (allowed && enabled) locator.updates(2_000).collect { value = it }
    }
    val send = { liveFor: Long? ->
        place?.let {
            onSend(it, liveFor)
            onDismiss()
        } ?: Toast.makeText(context, "Ainda procurando onde você está", Toast.LENGTH_SHORT).show()
        Unit
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            val here = place
            if (!allowed || !enabled) {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Localização", style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (!allowed) {
                            "Para mostrar onde você está, o Phup precisa ler a localização do celular. " +
                                "Ela só é lida enquanto esta tela está aberta ou enquanto você compartilha em tempo real, mesmo com o app fechado, até o tempo acabar ou você parar."
                        } else {
                            "A localização do celular está desligada."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = PhupColors.Muted,
                    )
                }
                if (!allowed) {
                    ActionRow(PhupIcons.Pin, "Permitir a localização") { ask() }
                    ActionRow(PhupIcons.Shield, "Abrir as permissões do app") {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    }
                } else {
                    ActionRow(PhupIcons.Pin, "Ligar a localização") { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                }
                return@Column
            }
            Box(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(150.dp).clip(RoundedCornerShape(18.dp)).background(PhupColors.Note),
                contentAlignment = Alignment.Center,
            ) {
                if (here == null) CircularProgressIndicator(color = PhupColors.Accent) else MapPicture(here, person = null, Modifier.fillMaxSize())
            }
            SourceRow(PhupIcons.Pin, if (here == null || here.accuracy < 1) "Enviar onde estou agora" else "Enviar onde estou agora (margem de ${here.accuracy.roundToInt()} m)") { send(null) }
            if (!to.isSelf) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Mostrar em tempo real", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${if (to.isGroup) "Quem está no grupo" else to.name} vê você se mover, mesmo com o app fechado, até o tempo acabar ou você parar.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PhupColors.Muted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Times.forEach { (label, time) ->
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(PhupColors.Soft)
                                    .clickable(role = Role.Button) { send(time) }
                                    .heightIn(min = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) { Text(label, style = MaterialTheme.typography.labelLarge, color = PhupColors.Accent) }
                        }
                    }
                }
            }
        }
    }
}

/** O mapa inteiro: a localização tocada e todas as que estão em tempo real na mesma conversa. */
@Composable
actual fun MapScreen(repository: ChatRepository, chatId: String, messageId: String, onBack: () -> Unit) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val me by repository.me.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val now = rememberNow()
    val chat = chats.find { it.contact.id == chatId }
    var selected by remember { mutableStateOf(messageId) }
    val shown = chat?.messages.orEmpty().filter { (it.content as? Content.Location)?.isLive(now) == true || it.id == messageId }
    val message = shown.find { it.id == selected } ?: shown.find { it.id == messageId }
    val content = message?.content as? Content.Location
    LaunchedEffect(content == null) { if (content == null) onBack() } // apagada enquanto o mapa estava aberto
    if (chat == null || message == null || content == null) return

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var frame by remember { mutableIntStateOf(0) }
    var following by remember { mutableStateOf(true) }
    LaunchedEffect(map, content.place, following) {
        val ready = map ?: return@LaunchedEffect
        if (following) ready.animateCamera(CameraUpdateFactory.newLatLngZoom(content.place.toLatLng(), maxOf(ready.cameraPosition.zoom, 14.0)))
    }

    Box(Modifier.fillMaxSize().background(PhupColors.Note)) {
        MapCanvas(content.place, onMove = { frame++ }, onDrag = { following = false }) { map = it }
        map?.let { ready ->
            for (item in shown) {
                val location = item.content as Content.Location
                val person = if (location.shared) chat.contactOf(item, me) else null
                val point = remember(frame, location.place) { ready.projection.toScreenLocation(location.place.toLatLng()) }
                var size by remember { mutableStateOf(IntSize.Zero) }
                MapMarker(
                    person,
                    Modifier
                        .offset { IntOffset(point.x.roundToInt() - size.width / 2, point.y.roundToInt() - size.height / 2) }
                        .onSizeChanged { size = it }
                        .clickable(interactionSource = null, indication = null, onClickLabel = "Centralizar") {
                            selected = item.id
                            following = true
                        },
                )
            }
        }
        RoundButton(
            PhupIcons.Back, "Voltar", onBack,
            Modifier.statusBarsPadding().padding(10.dp).shadow(4.dp, CircleShape), background = Color.White, tint = PhupColors.Accent,
        )
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Text(
                    "© OpenStreetMap · OpenMapTiles · OpenFreeMap",
                    Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.8f)).padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = PhupColors.Ink,
                )
                if (!following) {
                    RoundButton(
                        PhupIcons.Target, "Ir para a pessoa", { following = true },
                        Modifier.shadow(4.dp, CircleShape), background = Color.White, tint = PhupColors.Accent,
                    )
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .shadow(6.dp, RoundedCornerShape(20.dp))
                    .background(Color.White, RoundedCornerShape(20.dp))
                    .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val person = chat.contactOf(message, me)
                Avatar(person, 38.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        if (message.mine) "Você" else person.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (content.shared) content.status(now) else "Enviada às ${message.time}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PhupColors.Muted,
                    )
                }
                if (message.mine && content.isLive(now)) {
                    TextButton({ repository.stopSharing(chatId) }) { Text("Parar") }
                } else if (!message.mine) {
                    TextButton({ openRoute(context, content.place) }) { Text("Como chegar") }
                }
            }
        }
    }
}

private fun openRoute(context: Context, place: Place) {
    val point = "${place.latitude},${place.longitude}"
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$point?q=$point")))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Nenhum app de mapas neste celular", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun MapCanvas(start: Place, onMove: () -> Unit, onDrag: () -> Unit, onReady: (MapLibreMap) -> Unit) {
    val context = LocalContext.current
    val view = remember {
        MapLibre.getInstance(context.applicationContext)
        // Com uma textura, o mapa respeita o que o Compose desenha por cima.
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply {
            onCreate(null)
            getMapAsync { map ->
                map.uiSettings.isLogoEnabled = false
                map.uiSettings.isCompassEnabled = false
                map.uiSettings.isAttributionEnabled = false // está escrita acima do cartão
                map.uiSettings.isTiltGesturesEnabled = false
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(start.toLatLng(), 14.0))
                map.setStyle(Style.Builder().fromUri(MAP_STYLE))
                map.addOnCameraMoveListener { onMove() }
                map.addOnCameraIdleListener { onMove() }
                map.addOnCameraMoveStartedListener { if (it == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) onDrag() }
                onReady(map)
            }
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            // Sair da tela não passa pelos eventos acima.
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize()) { it.post(onMove) }
}
