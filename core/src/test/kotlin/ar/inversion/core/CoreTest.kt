package ar.inversion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertContentEquals

private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

class BtHomeTest {
    @Test fun ejemploOficial() {
        // Ejemplo de la especificación BTHome: 25,00 °C y 50,55 %
        val r = BtHome.parse(bytes(0x40, 0x02, 0xC4, 0x09, 0x03, 0xBF, 0x13))!!
        assertEquals(25.0, r.temperatureC)
        assertEquals(50.55, r.humidityPct)
    }

    @Test fun formatoPvvxConNegativo() {
        val r = BtHome.parse(bytes(0x40, 0x00, 7, 0x01, 90, 0x02, 0x18, 0xFC, 0x03, 0x88, 0x13, 0x0C, 0xB8, 0x0B))!!
        assertEquals(7, r.packetId); assertEquals(90, r.batteryPct)
        assertEquals(-10.0, r.temperatureC); assertEquals(50.0, r.humidityPct); assertEquals(3.0, r.voltageV)
    }

    @Test fun cifradoOVersionVieja() {
        assertNull(BtHome.parse(bytes(0x41, 0x02, 0, 0)))
        assertNull(BtHome.parse(bytes(0x20, 0x02, 0, 0)))
    }

    @Test fun truncado() {
        val r = BtHome.parse(bytes(0x40, 0x01, 80, 0x02, 0xC4))!!
        assertEquals(80, r.batteryPct); assertNull(r.temperatureC)
    }
}

class LinkTest {
    @Test fun ejemploHdlcDelDocumento() {
        val f = Hdlc.encode(bytes(0x04, 0x80, 0x7E, 0x28, 0x7D, 0x48))
        assertContentEquals(bytes(0x7E, 0x04, 0x80, 0x7D, 0x5E, 0x28, 0x7D, 0x5D, 0x48, 0x78, 0xD2, 0x7E), f)
    }

    @Test fun ejemploComandoNumeroDeSerie() {
        assertContentEquals(bytes(0, 0, 2, 0, 6, 0), Link.command(6))
    }

    @Test fun idaYVueltaEnFragmentosConRelleno() {
        val pkt = Link.authPrivacy("1234", "5678")
        val chunks = Link.chunks(Hdlc.encode(pkt))
        chunks.forEach { assertEquals(20, it.size) }
        val asm = HdlcAssembler()
        val got = chunks.flatMap { asm.feed(it) }
        assertEquals(1, got.size)
        val p = Link.parse(got[0]) as LinkPacket.Command
        assertEquals(130, p.command)
        assertEquals("12345678", String(p.params, Charsets.US_ASCII))
    }

    @Test fun ackYNack() {
        assertEquals(LinkPacket.Ack(130), Link.parse(bytes(4, 0, 2, 0, 130, 0)))
        assertEquals(LinkPacket.Nack(130, 11), Link.parse(bytes(5, 0, 4, 0, 130, 0, 11, 0)))
    }

    @Test fun tramaCorruptaSeDescarta() {
        val f = Hdlc.encode(Link.command(129)); f[3] = (f[3] + 1).toByte()
        assertEquals(0, HdlcAssembler().feed(f).size)
    }
}

class KestrelTest {
    @Test fun uuids() {
        assertEquals("03290310-eab4-dea1-b24e-44ec023874db", Kestrel.SENSOR_MEASUREMENTS)
    }

    @Test fun sensores() {
        // viento 2,500 m/s, 24,50 °C, globo invalido, 40,00 %, 1013,2 mb, 270°
        val b = bytes(0xC4, 0x09, 0x92, 0x09, 0x01, 0x80, 0xA0, 0x0F, 0x94, 0x27, 0x0E, 0x01, 0, 0, 0, 0, 0, 0, 0, 0)
        val s = Kestrel.parseSensors(b)!!
        assertEquals(2.5, s.windMs); assertEquals(9.0, s.windKmh!!, 1e-9)
        assertEquals(24.5, s.tempC); assertEquals(40.0, s.humidityPct); assertEquals(1013.2, s.pressureMb); assertEquals(270, s.directionDeg)
    }

    @Test fun deltaTYValorMalo() {
        assertEquals(5.25, Kestrel.parseDeltaT(bytes(0, 0, 0, 0x0D, 0x02, 0, 0)))
        assertNull(Kestrel.parseDeltaT(bytes(0, 0, 0, 0x01, 0x80, 0, 0)))
    }
}

class WindDirectionTest {
    @Test fun puntosCardinales() {
        assertEquals("N", WindDirection.point(0)); assertEquals("N", WindDirection.point(360)); assertEquals("N", WindDirection.point(338))
        assertEquals("NE", WindDirection.point(23)); assertEquals("O", WindDirection.point(270)); assertEquals("SO", WindDirection.point(225))
    }

    @Test fun laFlechaVaHaciaDondeSopla() {
        assertEquals(45, WindDirection.downwind(225)); assertEquals(180, WindDirection.downwind(0)); assertEquals(0, WindDirection.downwind(180))
    }

    @Test fun sinVientoNoHayDireccion() {
        assertNull(WindDirection.usable(225, 0.0)); assertNull(WindDirection.usable(null, 10.0)); assertNull(WindDirection.usable(225, null))
        assertEquals(225, WindDirection.usable(225, 8.0)); assertEquals(0, WindDirection.usable(360, 8.0))
    }
}

class WindLimitsTest {
    private fun level(w: Double) = Evaluator().evaluate(Snapshot(0, 600, listOf(25.0, 24.5, 24.0), w, 5.0)).level

    @Test fun vientoSegunElManual() {
        assertEquals(Level.STOP, level(2.9)); assertEquals(Level.OK, level(3.0)); assertEquals(Level.OK, level(4.0))
        assertEquals(Level.OK, level(15.0)); assertEquals(Level.STOP, level(15.1))
    }
}

class EvaluatorTest {
    private fun snap(sec: Long, temps: List<Double?>, w: Double = 10.0, dt: Double = 5.0, min: Int = 600) =
        Snapshot(sec, min, temps, w, dt)

    @Test fun buenasCondiciones() {
        assertEquals(Level.OK, Evaluator().evaluate(snap(0, listOf(25.0, 24.6, 24.2))).level)
    }

    @Test fun inversionSostenida() {
        val e = Evaluator()
        assertEquals(Level.WARN, e.evaluate(snap(0, listOf(20.0, 20.4, 20.8))).level)
        assertEquals(Level.WARN, e.evaluate(snap(149, listOf(20.0, 20.4, 20.8))).level)
        assertEquals(Level.STOP, e.evaluate(snap(150, listOf(20.0, 20.4, 20.8))).level)
        // una lectura sin inversión reinicia la cuenta
        e.evaluate(snap(160, listOf(20.0, 19.9, 19.5)))
        assertEquals(Level.WARN, e.evaluate(snap(170, listOf(20.0, 20.4, 20.8))).level)
    }

    @Test fun faltaSensorDeArriba() {
        val v = Evaluator().evaluate(snap(0, listOf(25.0, 24.6, null)))
        assertEquals(Level.WARN, v.level); assertNull(v.gradient)
    }

    @Test fun torreSinDatosAvisaUnaSolaVez() {
        val v = Evaluator().evaluate(snap(0, listOf(null, null, null)))
        assertEquals(Level.WARN, v.level)
        assertEquals(listOf("Torre sin datos: no se puede medir la inversión"), v.reasons)
    }

    @Test fun calmaYDeltaT() {
        assertEquals(Level.STOP, Evaluator().evaluate(snap(0, listOf(20.0, 20.0, 20.1), w = 2.0)).level)
        assertEquals(Level.STOP, Evaluator().evaluate(snap(0, listOf(25.0, 24.6, 24.2), dt = 11.0)).level)
        assertEquals(Level.STOP, Evaluator().evaluate(snap(0, listOf(25.0, 24.6, 24.2), w = 22.0)).level)
    }

    @Test fun deltaTPsicrometrico() {
        // 25 °C y 50 % de humedad: bulbo húmedo cerca de 18 °C
        assertEquals(7.0, Psychro.deltaT(25.0, 50.0), 0.3)
    }

    @Test fun calibracion() {
        val c = Calibration(3)
        repeat(10) { c.add(0, 20.22); c.add(1, 19.85); c.add(2, 20.08) }
        val o = assertNotNull(c.offsets())
        assertEquals(-0.17, o[0]); assertEquals(0.2, o[1]); assertEquals(-0.03, o[2])
    }
}
