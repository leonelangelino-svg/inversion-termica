package ar.inversion.core

/** Lectura decodificada de un anuncio BTHome v2 (service data UUID 0xFCD2). */
data class BtHomeReading(
    val packetId: Int? = null,
    val batteryPct: Int? = null,
    val temperatureC: Double? = null,
    val humidityPct: Double? = null,
    val voltageV: Double? = null,
)

object BtHome {
    const val SERVICE_UUID = "0000fcd2-0000-1000-8000-00805f9b34fb"

    // objectId -> (largo en bytes, factor, con signo)
    private data class Obj(val len: Int, val factor: Double, val signed: Boolean)

    private val OBJECTS = mapOf(
        0x00 to Obj(1, 1.0, false),   // packet id
        0x01 to Obj(1, 1.0, false),   // batería %
        0x02 to Obj(2, 0.01, true),   // temperatura °C
        0x03 to Obj(2, 0.01, false),  // humedad %
        0x0C to Obj(2, 0.001, false), // tensión V
        0x2E to Obj(1, 1.0, false),   // humedad % (1 byte)
        0x45 to Obj(2, 0.1, true),    // temperatura °C (0,1)
    )

    /**
     * Decodifica los bytes de service data (sin el UUID). Devuelve null si el anuncio
     * está cifrado o no es BTHome v2. Ignora objetos desconocidos al final.
     */
    fun parse(data: ByteArray): BtHomeReading? {
        if (data.isEmpty()) return null
        val info = data[0].toInt() and 0xFF
        if (info and 0x01 != 0) return null          // cifrado: no soportado
        if ((info shr 5) != 2) return null           // solo BTHome v2
        var r = BtHomeReading()
        var i = 1
        while (i < data.size) {
            val id = data[i].toInt() and 0xFF
            val o = OBJECTS[id] ?: break
            if (i + o.len >= data.size) break        // objeto truncado
            var v = 0L
            for (k in 0 until o.len) v = v or ((data[i + 1 + k].toLong() and 0xFF) shl (8 * k))
            if (o.signed && (v and (1L shl (8 * o.len - 1))) != 0L) v -= (1L shl (8 * o.len))
            val value = v * o.factor
            r = when (id) {
                0x00 -> r.copy(packetId = v.toInt())
                0x01 -> r.copy(batteryPct = v.toInt())
                0x02, 0x45 -> r.copy(temperatureC = Math.round(value * 1000) / 1000.0)
                0x03, 0x2E -> r.copy(humidityPct = Math.round(value * 1000) / 1000.0)
                0x0C -> r.copy(voltageV = Math.round(value * 1000) / 1000.0)
                else -> r
            }
            i += 1 + o.len
        }
        return r
    }
}
