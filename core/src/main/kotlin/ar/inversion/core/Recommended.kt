package ar.inversion.core

/**
 * Rangos recomendados que se muestran debajo de cada dato. Son solo de referencia: el semáforo usa [Thresholds].
 *
 * Fuente: Elorza, F. M. (2026), "Protección de cultivos con drones. Fundamentos técnicos y buenas prácticas",
 * CASAFE / Editorial Facultad de Agronomía (UBA). Viento y Delta T: secciones 7.3, 7.4 y 9.6.
 * Temperatura y humedad: sección 7.2, que no da un rango propio sino que marca como hostil más de 25 °C con menos de 50 %.
 */
object Recommended {
    val WIND_KMH = 3.0..15.0
    val DELTA_T = 2.0..8.0
    const val TEMP_MAX_C = 25.0
    const val HUMIDITY_MIN_PCT = 50.0
}
