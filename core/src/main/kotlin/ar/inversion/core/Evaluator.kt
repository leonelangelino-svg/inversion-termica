package ar.inversion.core

import kotlin.math.atan
import kotlin.math.pow
import kotlin.math.sqrt

enum class Level { OK, WARN, STOP }

data class Thresholds(
    val gStop: Double = 0.3,        // °C, arriba menos abajo
    val gNear: Double = -0.1,       // °C, perfil casi plano
    val persistSec: Int = 150,      // inversión sostenida antes de frenar
    // Viento en km/h, según el manual de buenas prácticas (ver Recommended): se aplica entre 3 y 15.
    val wCalm: Double = 3.0,
    val wLow: Double = 3.0,
    val wHigh: Double = 15.0,
    val wMax: Double = 15.0,
    val dtLow: Double = 2.0,
    val dtHigh: Double = 8.0,
    val dtMax: Double = 10.0,
    val sunriseMin: Int = 6 * 60,   // minutos desde medianoche
    val sunsetMin: Int = 20 * 60 + 10,
    val sensorTimeoutSec: Int = 30,
)

/** Una lectura de la torre ya corregida por calibración. null = sensor sin datos. */
data class Snapshot(
    val epochSec: Long,
    val minuteOfDay: Int,
    val tempsByHeight: List<Double?>,   // de abajo hacia arriba
    val windKmh: Double?,
    val deltaT: Double?,
)

data class Verdict(val level: Level, val reasons: List<String>, val gradient: Double?)

/** Reglas del semáforo. Guarda estado para exigir que la inversión se sostenga. */
class Evaluator(var t: Thresholds = Thresholds()) {
    private var invSince: Long? = null

    fun reset() { invSince = null }

    fun evaluate(s: Snapshot): Verdict {
        val stop = mutableListOf<String>()
        val warn = mutableListOf<String>()
        val bottom = s.tempsByHeight.firstOrNull()
        val top = s.tempsByHeight.lastOrNull()
        val noTower = s.tempsByHeight.all { it == null }
        if (!noTower) s.tempsByHeight.forEachIndexed { i, v -> if (v == null) warn += "Sensor ${i + 1} sin datos" }
        val g = if (bottom != null && top != null) top - bottom else null

        if (g == null) {
            invSince = null
            warn += if (noTower) "Torre sin datos: no se puede medir la inversión"
                    else "No se puede medir la inversión: falta el sensor de arriba o el de abajo"
        } else if (g >= t.gStop) {
            val since = invSince ?: s.epochSec.also { invSince = it }
            val held = s.epochSec - since
            if (held >= t.persistSec) stop += "Inversión: arriba ${fmt(g)} °C más caliente hace ${held / 60} min"
            else warn += "Se está formando una inversión (${fmt(g)} °C)"
        } else {
            invSince = null
            if (g >= t.gNear) warn += "Perfil casi plano: el aire no mezcla"
        }

        val w = s.windKmh
        if (w == null) warn += "Sin datos de viento"
        else {
            if (w < t.wCalm) stop += "Viento calmo (${fmt(w)} km/h)" + if (g != null && g >= 0) " con aire estable" else ""
            else if (w < t.wLow) warn += "Viento bajo (${fmt(w)} km/h)"
            if (w > t.wMax) stop += "Viento fuerte (${fmt(w)} km/h)"
            else if (w > t.wHigh) warn += "Viento alto (${fmt(w)} km/h)"
        }

        val dt = s.deltaT
        if (dt == null) warn += "Sin Delta T"
        else if (dt > t.dtMax) stop += "Delta T ${fmt(dt)}: evaporación excesiva"
        else if (dt > t.dtHigh) warn += "Delta T alto (${fmt(dt)})"
        else if (dt < t.dtLow) warn += "Delta T bajo (${fmt(dt)})"

        val m = s.minuteOfDay
        if (m >= t.sunsetMin - 60 || m <= t.sunriseMin + 60) warn += "Cerca de la puesta o salida del sol"

        return when {
            stop.isNotEmpty() -> Verdict(Level.STOP, stop, g)
            warn.isNotEmpty() -> Verdict(Level.WARN, warn, g)
            else -> Verdict(Level.OK, listOf("Temperatura baja con la altura, viento y Delta T en rango"), g)
        }
    }

    companion object {
        fun fmt(v: Double) = String.format(java.util.Locale("es", "AR"), "%.1f", v)
    }
}

object Psychro {
    /** Delta T = bulbo seco menos bulbo húmedo (aproximación de Stull, 2011). */
    fun deltaT(tC: Double, rh: Double): Double {
        val tw = tC * atan(0.151977 * sqrt(rh + 8.313659)) + atan(tC + rh) - atan(rh - 1.676331) +
            0.00391838 * rh.pow(1.5) * atan(0.023101 * rh) - 4.686035
        return tC - tw
    }
}

/** Calibración: con los sensores juntos, cada uno se corrige hacia el promedio de todos. */
class Calibration(private val n: Int) {
    private val sums = DoubleArray(n)
    private val counts = IntArray(n)

    fun add(index: Int, temp: Double) { sums[index] += temp; counts[index]++ }
    fun samples() = counts.minOrNull() ?: 0

    /** Correcciones a sumar a cada sensor, o null si falta algún sensor. */
    fun offsets(): DoubleArray? {
        if (counts.any { it == 0 }) return null
        val means = DoubleArray(n) { sums[it] / counts[it] }
        val avg = means.average()
        return DoubleArray(n) { Math.round((avg - means[it]) * 100) / 100.0 }
    }
}
