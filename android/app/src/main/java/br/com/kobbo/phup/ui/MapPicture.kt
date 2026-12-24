package br.com.kobbo.phup.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.Place
import br.com.kobbo.phup.location.distanceTo
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshot
import org.maplibre.android.snapshotter.MapSnapshotter

/** Mapas do OpenStreetMap, servidos pelo OpenFreeMap, que não pede chave nem cadastro. */
const val MAP_STYLE = "https://tiles.openfreemap.org/styles/liberty"
private const val ZOOM = 15.0

/** Distância que o ponto pode andar antes de valer a pena desenhar outro mapa. */
private const val STALE = 25f

fun Place.toLatLng() = LatLng(latitude, longitude)

private object MapPictures {
    private val cache = LruCache<String, Bitmap>(16)
    private val turn = Mutex()

    fun key(place: Place, width: Int, height: Int) = "%.4f/%.4f/%d/%d".format(Locale.ROOT, place.latitude, place.longitude, width, height)

    fun ready(key: String): Bitmap? = cache.get(key)

    /** Um por vez: cada um ocupa a placa de vídeo. As medidas são em dp. */
    suspend fun draw(context: Context, place: Place, width: Int, height: Int, density: Float): Bitmap? = turn.withLock {
        val key = key(place, width, height)
        cache.get(key) ?: withContext(Dispatchers.Main) {
            withTimeoutOrNull(20_000) { snapshot(context, place, width, height, density) }
        }?.also { cache.put(key, it) }
    }

    private suspend fun snapshot(context: Context, place: Place, width: Int, height: Int, density: Float) =
        suspendCancellableCoroutine { result ->
            MapLibre.getInstance(context)
            val options = MapSnapshotter.Options(width, height)
                .withPixelRatio(density)
                .withStyleBuilder(Style.Builder().fromUri(MAP_STYLE))
                .withCameraPosition(CameraPosition.Builder().target(place.toLatLng()).zoom(ZOOM).build())
                .withLogo(false)
            val shotter = MapSnapshotter(context, options)
            shotter.start(
                object : MapSnapshotter.SnapshotReadyCallback {
                    override fun onSnapshotReady(snapshot: MapSnapshot) {
                        if (result.isActive) result.resume(snapshot.bitmap)
                    }
                },
                object : MapSnapshotter.ErrorHandler {
                    override fun onError(error: String) {
                        if (result.isActive) result.resume(null)
                    }
                },
            )
            result.invokeOnCancellation { shotter.cancel() }
        }
}

/** Uma imagem parada do mapa, com [person] ou um alfinete no lugar exato. Sem rede, só o marcador aparece. */
@Composable
fun MapPicture(place: Place, person: Contact?, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val density = LocalDensity.current.density
    var drawn by remember { mutableStateOf(place) }
    if (drawn.distanceTo(place) > STALE) drawn = place
    BoxWithConstraints(modifier.background(PhupColors.Note), contentAlignment = Alignment.Center) {
        val width = maxWidth.value.toInt()
        val height = maxHeight.value.toInt()
        val picture by produceState(MapPictures.ready(MapPictures.key(drawn, width, height)), drawn, width, height) {
            MapPictures.draw(context, drawn, width, height, density)?.let { value = it }
        }
        picture?.let { Image(it.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        MapMarker(person)
    }
}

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
