package ar.inversion.core

/** UUIDs y formato de las características de medición de la Kestrel 5000 (NK doc 355204, Apéndice A). */
object Kestrel {
    private fun nk(short: Int) = "0329%04x-eab4-dea1-b24e-44ec023874db".format(short)

    val SERVICE = nk(0x0000)
    val MEASUREMENT_STATUS = nk(0x0300)
    val SENSOR_MEASUREMENTS = nk(0x0310)
    val DERIVED_2 = nk(0x0330)
    val DERIVED_3 = nk(0x0340)
    val SETTINGS = nk(0x0101)

    const val MASS_SERVICE = "85920000-0338-4b83-ae4a-ac1d217adb03"
    const val MASS_P2C = "85920001-0338-4b83-ae4a-ac1d217adb03"
    const val MASS_C2P = "85920002-0338-4b83-ae4a-ac1d217adb03"
    const val CCCD = "00002902-0000-1000-8000-00805f9b34fb"

    /** Identificador de Nielsen-Kellerman en los datos de fabricante del anuncio Bluetooth. */
    const val COMPANY_ID = 0x00EA

    /** Nombre de fábrica de la serie 5000: modelo, guion y número de serie ("WEATHER - 12345678"). */
    private val FACTORY_NAME = Regex("(WEATHER|AGRICULTR|ENVIRO|FIRE|HEAT|PRO|LIVESTOCK|CATTLE|RACING|BALLISTIC|ELITE)\\s*-.*", RegexOption.IGNORE_CASE)

    /** El nombre se puede cambiar en el equipo, por eso también valen el servicio y el fabricante. */
    fun looksLike(name: String?, hasService: Boolean, hasCompanyId: Boolean): Boolean =
        hasService || hasCompanyId || (name != null && FACTORY_NAME.matches(name.trim()))

    private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun s16(b: ByteArray, i: Int) = u16(b, i).toShort().toInt()

    data class Sensors(
        val windMs: Double?, val tempC: Double?, val humidityPct: Double?,
        val pressureMb: Double?, val directionDeg: Int?,
    ) { val windKmh get() = windMs?.let { it * 3.6 } }

    fun parseSensors(b: ByteArray): Sensors? {
        if (b.size < 12) return null
        val w = u16(b, 0); val t = s16(b, 2); val rh = u16(b, 6); val p = u16(b, 8); val d = u16(b, 10)
        return Sensors(
            windMs = if (w == 0xFFFF) null else w / 1000.0,
            tempC = if (u16(b, 2) == 0x8001) null else t / 100.0,
            humidityPct = if (rh == 0xFFFF) null else rh / 100.0,
            pressureMb = if (p == 0xFFFF) null else p / 10.0,
            directionDeg = if (d == 0xFFFF) null else d,
        )
    }

    /** Delta T, bytes 3-4 de Derived Measurements 3 (int16, x0,01 °C). */
    fun parseDeltaT(b: ByteArray): Double? {
        if (b.size < 5) return null
        return if (u16(b, 3) == 0x8001) null else s16(b, 3) / 100.0
    }

    /**
     * Ajustes (20 bytes): solo cambia la tasa de transmisión (byte 4); el resto con
     * el valor "no tocar" que define el documento.
     */
    fun settingsTransmissionRate(seconds: Int): ByteArray {
        require(seconds in 2..60)
        val b = ByteArray(20)
        b[0] = 0xFF.toByte(); b[1] = 0xFF.toByte(); b[2] = 0xFF.toByte() // intervalo de registro
        b[3] = 0xFF.toByte()                                            // wrap
        b[4] = seconds.toByte()                                         // tasa de transmisión
        b[5] = 0xFF.toByte(); b[6] = 0xFF.toByte()                      // seguridad, setup
        b[7] = 0x01; b[8] = 0x80.toByte()                               // altitud: 0x8001 LSB primero
        b[9] = 0xFF.toByte()                                            // auto apagado
        return b
    }
}
