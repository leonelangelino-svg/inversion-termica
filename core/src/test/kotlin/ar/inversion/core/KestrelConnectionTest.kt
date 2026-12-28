package ar.inversion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Kestrel simulada según el documento: responde por HDLC en bloques de 20 bytes. */
private class FakeKestrel(val private: Boolean, val pin: String, var boundTo: String? = null) {
    val commands = ArrayList<String>()
    private val asm = HdlcAssembler()

    fun receive(chunk: ByteArray): List<ByteArray> = asm.feed(chunk).flatMap { answer(Link.parse(it)!!) }.flatMap { Link.chunks(Hdlc.encode(it)) }

    private fun le(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
    private fun ack(c: Int) = Link.ack(c)
    private fun nack(c: Int) = Link.packet(Link.TYPE_NACK, le(c) + le(11))

    private fun answer(p: LinkPacket): List<ByteArray> {
        if (p !is LinkPacket.Command) return emptyList()
        if (p.command == 129) { commands += "estado"; return listOf(ack(129), Link.packet(Link.TYPE_DATA, byteArrayOf(if (private) 1 else 0))) }
        val sentPin = String(p.params, 0, 4, Charsets.US_ASCII)
        val host = p.params.copyOfRange(4, 8)
        val release = host.all { it.toInt() == 0 }
        commands += if (release) "liberar" else "pin"
        if (sentPin != pin) return listOf(nack(130))
        if (release) { boundTo = null; return listOf(ack(130)) }
        val h = String(host, Charsets.US_ASCII)
        if (boundTo != null && boundTo != h) return listOf(nack(130))
        boundTo = h
        return listOf(ack(130))
    }
}

class KestrelConnectionTest {
    private fun run(k: FakeKestrel, pin: String): PrivacyHandshake.Action {
        val hs = PrivacyHandshake(pin, "5678")
        val asm = HdlcAssembler()
        val todo = ArrayDeque(hs.start())
        while (todo.isNotEmpty()) {
            val a = todo.removeFirst()
            if (a !is PrivacyHandshake.Action.Send) return a
            for (c in Link.chunks(Hdlc.encode(a.packet))) for (r in k.receive(c)) for (f in asm.feed(r)) todo.addAll(hs.on(Link.parse(f)!!))
        }
        error("El diálogo quedó sin terminar")
    }

    @Test fun sinModoPrivado() {
        val k = FakeKestrel(false, "1234")
        assertTrue(run(k, "") is PrivacyHandshake.Action.Ready)
        assertEquals(listOf("estado"), k.commands)
    }

    @Test fun conPinCorrecto() {
        val k = FakeKestrel(true, "1234")
        assertTrue(run(k, "1234") is PrivacyHandshake.Action.Ready)
        assertEquals("5678", k.boundTo)
    }

    @Test fun vinculadaAOtroTelefono() {
        val k = FakeKestrel(true, "1234", boundTo = "9999")
        assertTrue(run(k, "1234") is PrivacyHandshake.Action.Ready)
        assertEquals(listOf("estado", "pin", "liberar", "pin"), k.commands)
        assertEquals("5678", k.boundTo)
    }

    @Test fun pinMalNoInsiste() {
        val k = FakeKestrel(true, "1234", boundTo = "9999")
        assertTrue(run(k, "1111") is PrivacyHandshake.Action.Rejected)
        assertEquals(listOf("estado", "pin", "liberar"), k.commands)
        assertEquals("9999", k.boundTo)
    }

    @Test fun faltaPin() = assertTrue(run(FakeKestrel(true, "1234"), "") is PrivacyHandshake.Action.NeedPin)

    @Test fun rechazoDeOtroComandoNoEsPinMalo() {
        val hs = PrivacyHandshake("1234", "5678")
        hs.start(); hs.on(LinkPacket.Data(byteArrayOf(1)))
        assertTrue(hs.on(LinkPacket.Nack(0xFFFF, 4)).isEmpty())
        assertFalse(hs.finished)
        assertTrue(hs.on(LinkPacket.Ack(130)).single() is PrivacyHandshake.Action.Ready)
    }

    @Test fun sinRespuestaSigueIgual() {
        val hs = PrivacyHandshake("1234", "5678"); hs.start()
        assertTrue(hs.timeout().single() is PrivacyHandshake.Action.Ready)
        assertTrue(hs.timeout().isEmpty())
    }

    @Test fun reconoceLaKestrelPorNombreServicioOFabricante() {
        assertTrue(Kestrel.looksLike("WEATHER - 2345678", false, false))
        assertTrue(Kestrel.looksLike("Mi estacion", true, false))
        assertTrue(Kestrel.looksLike(null, false, true))
        assertFalse(Kestrel.looksLike("PROYECTOR SALA", false, false))
        assertFalse(Kestrel.looksLike(null, false, false))
    }
}
