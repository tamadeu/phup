package br.com.kobbo.phup.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import br.com.kobbo.phup.data.Place
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Onde este aparelho está, pelo próprio Android. */
class Locator(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private val precise get() = granted(Manifest.permission.ACCESS_FINE_LOCATION)

    /** A pessoa pode ter liberado só a localização aproximada. */
    val allowed get() = precise || granted(Manifest.permission.ACCESS_COARSE_LOCATION)
    val enabled get() = LocationManagerCompat.isLocationEnabled(manager)

    private fun sources(): List<String> {
        val fused = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) LocationManager.FUSED_PROVIDER else null
        val known = manager.allProviders
        return buildList {
            if (fused != null && fused in known) add(fused) else if (LocationManager.NETWORK_PROVIDER in known) add(LocationManager.NETWORK_PROVIDER)
            if (precise && LocationManager.GPS_PROVIDER in known) add(LocationManager.GPS_PROVIDER)
        }
    }

    /** Só chame com [allowed]. */
    @SuppressLint("MissingPermission")
    fun updates(interval: Long): Flow<Place> = callbackFlow {
        var best: Place? = null
        fun offer(location: Location) {
            val place = location.toPlace()
            val last = best
            // Uma fonte menos precisa não faz o ponto pular enquanto a melhor está respondendo.
            val worse = last != null && place.accuracy > last.accuracy * 1.5f + 10 && place.at - last.at < 20_000
            if (!place.isValid || worse || (last != null && place.at < last.at)) return
            best = place
            trySend(place)
        }
        val listener = LocationListenerCompat(::offer)
        val request = LocationRequestCompat.Builder(interval).setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build()
        try {
            val sources = sources()
            sources.mapNotNull(manager::getLastKnownLocation)
                .filter { it.toPlace().at > System.currentTimeMillis() - 60_000 }
                .minByOrNull { it.accuracy }?.let(::offer)
            for (source in sources) {
                LocationManagerCompat.requestLocationUpdates(manager, source, request, listener, Looper.getMainLooper())
            }
        } catch (_: SecurityException) {
            close() // a permissão foi retirada agora
        }
        awaitClose { LocationManagerCompat.removeUpdates(manager, listener) }
    }.conflate()

    /** O relógio do GPS pode não bater com o do aparelho, então vale a idade da leitura. */
    private fun Location.toPlace(): Place {
        val age = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos).coerceAtLeast(0) / 1_000_000
        return Place(latitude, longitude, if (hasAccuracy()) accuracy else 0f, System.currentTimeMillis() - age)
    }
}

/** Distância em metros. */
fun Place.distanceTo(other: Place): Float =
    FloatArray(1).also { Location.distanceBetween(latitude, longitude, other.latitude, other.longitude, it) }[0]
