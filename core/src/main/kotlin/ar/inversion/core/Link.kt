package ar.inversion.core

/**
 * Protocolo LiNK de Kestrel (NK doc 355204): paquetes de 4 bytes de cabecera
 * (tipo, largo) en little-endian, dentro de una trama HDLC con FCS CRC-16/X-25.
 * Documentación confidencial de Nielsen-Kellerman: este repositorio debe ser privado.
 */
object Hdlc {
    private const val FLAG = 0x7E
    private const val ESC = 0x7D

    fun crc(data: ByteArray): Int {
        var c = 0xFFFF
        for (b in data) {
            c = c xor (b.toInt() and 0xFF)
            repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0x8408 else c ushr 1 }
        }
        return (c xor 0xFFFF) and 0xFFFF
    }

    fun encode(payload: ByteArray): ByteArray {
        val fcs = crc(payload)
        val raw = payload + byteArrayOf((fcs and 0xFF).toByte(), (fcs shr 8).toByte())
        val out = ArrayList<Byte>(raw.size + 8)
        out.add(FLAG.toByte())
        for (b in raw) {
            val v = b.toInt() and 0xFF
            if (v == FLAG || v == ESC) { out.add(ESC.toByte()); out.add((v xor 0x20).toByte()) } else out.add(b)
        }
        out.add(FLAG.toByte())
        return out.toByteArray()
    }

    /** Decodifica el contenido entre banderas (sin las 0x7E). Null si el FCS no coincide. */
    fun decodeBody(body: ByteArray): ByteArray? {
        val out = ArrayList<Byte>(body.size)
        var esc = false
        for (b in body) {
            val v = b.toInt() and 0xFF
            if (esc) { out.add((v xor 0x20).toByte()); esc = false }
            else if (v == ESC) esc = true
            else out.add(b)
        }
        if (out.size < 2) return null
        val data = out.subList(0, out.size - 2).toByteArray()
        val fcs = (out[out.size - 2].toInt() and 0xFF) or ((out[out.size - 1].toInt() and 0xFF) shl 8)
        return if (crc(data) == fcs) data else null
    }
}

/** Junta los fragmentos de 20 bytes que llegan por indicación y entrega tramas completas. */
class HdlcAssembler {
    private val buf = ArrayList<Byte>()
    private var inFrame = false

    fun feed(chunk: ByteArray): List<ByteArray> {
        val frames = ArrayList<ByteArray>()
        for (b in chunk) {
            val v = b.toInt() and 0xFF
            if (v == 0x7E) {
                if (inFrame && buf.isNotEmpty()) {
                    Hdlc.decodeBody(buf.toByteArray())?.let { frames.add(it) }
                    buf.clear(); inFrame = false
                } else { buf.clear(); inFrame = true }
            } else if (inFrame) buf.add(b)
            // bytes fuera de una trama (relleno con ceros) se descartan
        }
        return frames
    }
}

sealed class LinkPacket {
    data class Ack(val command: Int) : LinkPacket()
    data class Nack(val command: Int, val reason: Int) : LinkPacket()
    data class Command(val command: Int, val params: ByteArray) : LinkPacket()
    data class Data(val data: ByteArray) : LinkPacket()
    data class Other(val type: Int, val data: ByteArray) : LinkPacket()
}

object Link {
    const val TYPE_COMMAND = 0
    const val TYPE_DATA = 3
    const val TYPE_ACK = 4
    const val TYPE_NACK = 5

    const val CMD_GET_PRIVACY_STATUS = 129
    const val CMD_AUTH_PRIVACY = 130

    private fun u16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
    private fun rd16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)

    fun packet(type: Int, data: ByteArray): ByteArray = u16(type) + u16(data.size) + data

    fun command(code: Int, params: ByteArray = ByteArray(0)): ByteArray =
        packet(TYPE_COMMAND, u16(code) + params)

    fun ack(code: Int = 0xFFFF): ByteArray = packet(TYPE_ACK, u16(code))

    /** Comando 130: PIN de la Kestrel + PIN propio de esta app, 4 dígitos ASCII cada uno. */
    fun authPrivacy(peripheralPin: String, hostPin: String): ByteArray {
        require(peripheralPin.length == 4 && peripheralPin.all { it.isDigit() }) { "PIN de 4 dígitos" }
        require(hostPin.length == 4 && hostPin.all { it.isDigit() }) { "PIN de 4 dígitos" }
        return command(CMD_AUTH_PRIVACY, (peripheralPin + hostPin).toByteArray(Charsets.US_ASCII))
    }

    /** Libera la Kestrel para que otro teléfono pueda vincularse (PIN de host en ceros). */
    fun releasePrivacy(peripheralPin: String): ByteArray =
        command(CMD_AUTH_PRIVACY, peripheralPin.toByteArray(Charsets.US_ASCII) + ByteArray(4))

    fun parse(p: ByteArray): LinkPacket? {
        if (p.size < 4) return null
        val type = rd16(p, 0)
        val size = rd16(p, 2)
        if (p.size < 4 + size) return null
        val d = p.copyOfRange(4, 4 + size)
        return when (type) {
            TYPE_ACK -> if (d.size >= 2) LinkPacket.Ack(rd16(d, 0)) else null
            TYPE_NACK -> if (d.size >= 4) LinkPacket.Nack(rd16(d, 0), rd16(d, 2)) else null
            TYPE_COMMAND -> if (d.size >= 2) LinkPacket.Command(rd16(d, 0), d.copyOfRange(2, d.size)) else null
            TYPE_DATA -> LinkPacket.Data(d)
            else -> LinkPacket.Other(type, d)
        }
    }

    /** Parte un paquete ya enmarcado en bloques de [size] bytes rellenos con ceros. */
    fun chunks(frame: ByteArray, size: Int = 20): List<ByteArray> =
        frame.toList().chunked(size).map { it.toByteArray().copyOf(size) }
}
