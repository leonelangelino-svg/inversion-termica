package ar.inversion.core

/** Dirección del viento: siempre se nombra por el punto desde donde sopla ("del SO"). */
object WindDirection {
    private val POINTS = listOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")

    /** Con menos viento que esto la dirección no significa nada. */
    const val MIN_WIND_KMH = 1.0

    fun point(deg: Int): String = POINTS[((deg.mod(360) + 22.5) / 45).toInt() % 8]

    /** Hacia dónde va el viento, que es hacia donde va la deriva. */
    fun downwind(deg: Int): Int = (deg + 180).mod(360)

    /** Dirección para mostrar, o null si falta el dato o no hay viento. */
    fun usable(deg: Int?, windKmh: Double?): Int? =
        if (deg == null || deg !in 0..360 || windKmh == null || windKmh < MIN_WIND_KMH) null else deg.mod(360)
}
