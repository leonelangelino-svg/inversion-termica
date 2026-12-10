package ar.inversion.app

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper

/** Posición del teléfono mientras hay un trabajo en curso (sin servicios de Google). */
class Gps(ctx: Context) {
    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    var last: Location? = null
        private set
    private var running = false
    private val listener = LocationListener { loc -> if (better(loc)) last = loc }

    private fun better(l: Location): Boolean {
        val p = last ?: return true
        return l.time - p.time > 120_000 || l.accuracy <= p.accuracy + 20
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        try {
            for (prov in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (!lm.allProviders.contains(prov)) continue
                lm.getLastKnownLocation(prov)?.let { if (System.currentTimeMillis() - it.time < 10 * 60_000 && better(it)) last = it }
                lm.requestLocationUpdates(prov, 30_000L, 10f, listener, Looper.getMainLooper())
            }
            running = true
        } catch (_: SecurityException) {
        } catch (_: IllegalArgumentException) {
        }
    }

    fun stop() {
        if (!running) return
        runCatching { lm.removeUpdates(listener) }
        running = false
    }

    /** Última posición si tiene menos de 5 minutos. */
    fun fresh(): Location? = last?.takeIf { System.currentTimeMillis() - it.time < 5 * 60_000 }
}
