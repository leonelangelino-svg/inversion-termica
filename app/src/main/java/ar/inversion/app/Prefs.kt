package ar.inversion.app

import android.content.Context
import ar.inversion.core.Thresholds
import kotlin.random.Random

/** Configuración guardada en el teléfono. */
class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("inversion", Context.MODE_PRIVATE)

    var heights: List<Double>
        get() = (p.getString("heights", null) ?: "0.5,2.5,5.0").split(",").map { it.toDouble() }
        set(v) = p.edit().putString("heights", v.joinToString(",")).apply()

    /** Dirección MAC del sensor asignado a cada altura (de abajo hacia arriba). */
    var sensorMacs: List<String?>
        get() = (0 until 3).map { p.getString("mac$it", null) }
        set(v) = p.edit().apply { v.forEachIndexed { i, m -> putString("mac$i", m) } }.apply()

    var offsets: DoubleArray
        get() = DoubleArray(3) { p.getFloat("off$it", 0f).toDouble() }
        set(v) = p.edit().apply { v.forEachIndexed { i, o -> putFloat("off$i", o.toFloat()) } }.apply()

    var kestrelMac: String?
        get() = p.getString("kestrelMac", null)
        set(v) = p.edit().putString("kestrelMac", v).apply()

    var kestrelPin: String
        get() = p.getString("kestrelPin", "") ?: ""
        set(v) = p.edit().putString("kestrelPin", v).apply()

    /** PIN propio de esta app ante la Kestrel; se genera una sola vez. */
    val hostPin: String
        get() = p.getString("hostPin", null) ?: "%04d".format(Random.nextInt(10000)).also {
            p.edit().putString("hostPin", it).apply()
        }

    /** 0 = según el teléfono, 1 = día, 2 = noche. */
    var themeMode: Int
        get() = p.getInt("themeMode", 0)
        set(v) = p.edit().putInt("themeMode", v).apply()

    var setKestrelRate: Boolean
        get() = p.getBoolean("setRate", true)
        set(v) = p.edit().putBoolean("setRate", v).apply()

    var thresholds: Thresholds
        get() {
            val d = Thresholds()
            return d.copy(
                gStop = p.getFloat("gStop", d.gStop.toFloat()).toDouble(),
                persistSec = p.getInt("persistSec", d.persistSec),
                wCalm = p.getFloat("wCalm", d.wCalm.toFloat()).toDouble(),
                // Lo guardado antes de adoptar el manual (frenaba a 20 km/h) no se usa.
                wMax = if (p.getBoolean("windManual", false)) p.getFloat("wMax", d.wMax.toFloat()).toDouble() else d.wMax,
                dtMax = p.getFloat("dtMax", d.dtMax.toFloat()).toDouble(),
                sunriseMin = p.getInt("sunrise", d.sunriseMin),
                sunsetMin = p.getInt("sunset", d.sunsetMin),
            )
        }
        set(t) = p.edit()
            .putBoolean("windManual", true)
            .putFloat("gStop", t.gStop.toFloat()).putInt("persistSec", t.persistSec)
            .putFloat("wCalm", t.wCalm.toFloat()).putFloat("wMax", t.wMax.toFloat())
            .putFloat("dtMax", t.dtMax.toFloat()).putInt("sunrise", t.sunriseMin).putInt("sunset", t.sunsetMin)
            .apply()
}
