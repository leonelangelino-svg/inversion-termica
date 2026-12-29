package ar.inversion.core

import kotlin.test.*

private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

class SwitchBotTest {
    private fun check(mfr: String, svc: String?, t: Double, h: Double, batt: Int?) {
        val r = SwitchBot.parse(hex(mfr), svc?.let { hex(it) })!!
        assertEquals(t, r.temperatureC); assertEquals(h, r.humidityPct); assertEquals(batt, r.batteryPct)
        assertNull(r.packetId)
    }

    // Anuncios de las pruebas de Theengs Decoder y pySwitchbot, sin el ID de empresa (6909).
    @Test fun anunciosPublicados() {
        check("aabbccddeeff8b0305993200", "770064", 25.5, 50.0, 100)
        check("aabbccddeeff940b039a5000", "7700e4", 26.3, 80.0, 100)
        check("aabbccddeeffe30f090f2a00", "770041", -15.9, 42.0, 65)
        check("aabbccddeeffe00f06983500", "7700e4", 24.6, 53.0, 100)
    }

    @Test fun sinRespuestaDeEscaneoNoHayBateria() = check("aabbccddeeff8b0305993200", null, 25.5, 50.0, null)

    @Test fun ceroYBajoCero() {
        check("aabbccddeeff000005003200", null, -0.5, 50.0, null)
        check("aabbccddeeff000000003200", null, 0.0, 50.0, null)
    }

    @Test fun invalidos() {
        assertNull(SwitchBot.parse(null, hex("770064")))
        assertNull(SwitchBot.parse(hex("aabbccddeeff0d275514"), null))
        assertNull(SwitchBot.parse(hex("aabbccddeeff000000000000"), null))
        assertNull(SwitchBot.parse(hex("aabbccddeeff00000f993200"), null))
    }

    @Test fun reconoceSoloElModelo() {
        assertTrue(SwitchBot.isOutdoorMeter(hex("770064"))); assertTrue(SwitchBot.isOutdoorMeter(hex("570064")))
        assertFalse(SwitchBot.isOutdoorMeter(hex("78003c"))); assertFalse(SwitchBot.isOutdoorMeter(hex("350064")))
        assertFalse(SwitchBot.isOutdoorMeter(null)); assertFalse(SwitchBot.isOutdoorMeter(ByteArray(0)))
    }
}
