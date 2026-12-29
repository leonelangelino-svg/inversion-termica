package ar.inversion.core

/**
 * SwitchBot Indoor/Outdoor Thermo-Hygrometer (W3400010), leído de sus anuncios sin conectarse.
 * Temperatura y humedad van en los datos de fabricante; modelo y batería, en los de servicio.
 * Formato contrastado con pySwitchbot (meter.py) y Theengs Decoder (SBOT_json.h).
 */
object SwitchBot {
    const val COMPANY_ID = 0x0969
    const val SERVICE_UUID = "0000fd3d-0000-1000-8000-00805f9b34fb"

    /** El primer byte de servicio es el modelo: 'w' ('W' en modo de vinculación). */
    fun isOutdoorMeter(service: ByteArray?): Boolean =
        service != null && service.isNotEmpty() && (service[0].toInt() and 0x7F).let { it == 'w'.code || it == 'W'.code }

    /**
     * [mfr] son los datos de fabricante sin el ID de empresa, como los entrega Android:
     * 6 bytes de MAC, 2 de estado, décimas, signo y grados, humedad. Null si no hay una medición válida.
     */
    fun parse(mfr: ByteArray?, service: ByteArray?): BtHomeReading? {
        if (mfr == null || mfr.size < 11) return null
        val tenths = mfr[8].toInt() and 0x0F
        val whole = mfr[9].toInt() and 0x7F
        val positive = mfr[9].toInt() and 0x80 != 0
        val hum = mfr[10].toInt() and 0x7F
        if (tenths > 9 || hum > 100) return null
        if (whole == 0 && tenths == 0 && hum == 0) return null   // todavía sin medir
        val t = (whole * 10 + tenths) / 10.0
        return BtHomeReading(
            batteryPct = service?.takeIf { it.size >= 3 }?.let { it[2].toInt() and 0x7F },
            temperatureC = if (positive || t == 0.0) t else -t,
            humidityPct = hum.toDouble(),
        )
    }
}
