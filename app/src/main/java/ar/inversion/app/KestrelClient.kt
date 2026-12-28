package ar.inversion.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import ar.inversion.core.Hdlc
import ar.inversion.core.HdlcAssembler
import ar.inversion.core.Kestrel
import ar.inversion.core.Link
import ar.inversion.core.LinkPacket
import ar.inversion.core.PrivacyHandshake
import java.util.UUID

/**
 * Conexión a la Kestrel 5500 por LiNK (BLE). Flujo:
 * 1. Espera a que el escaneo vea la Kestrel elegida, se conecta y descubre servicios.
 * 2. Activa indicaciones del canal Mass Transfer y resuelve el modo privado ([PrivacyHandshake]).
 * 3. Se suscribe a las mediciones (sensores y Delta T) y pide que las mande cada 2 s.
 * 4. Si las mediciones no llegan solas, las lee a pedido.
 *
 * Todo el estado se toca solo desde el hilo principal: los avisos de Android se pasan con [handler].
 */
@SuppressLint("MissingPermission")
class KestrelClient(
    private val ctx: Context,
    private val pin: () -> String,
    private val hostPin: () -> String,
    private val setRate: () -> Boolean,
    private val onStatus: (String) -> Unit,
    private val onSensors: (Kestrel.Sensors) -> Unit,
    private val onDeltaT: (Double?) -> Unit,
    private val diag: Diagnostics,
) {
    private enum class Phase { IDLE, SEARCHING, CONNECTING, HANDSHAKE, RELEASING, STREAMING, FAILED }
    private class Op(val label: String, val run: () -> Boolean)

    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var mac: String? = null
    private var device: BluetoothDevice? = null
    private var phase = Phase.IDLE
    private var asm = HdlcAssembler()
    private var handshake: PrivacyHandshake? = null
    private val ops = ArrayDeque<Op>()
    private var current: Op? = null
    private var gotData = false
    private var lastDataMs = 0L

    private fun uuid(s: String) = UUID.fromString(s)
    private fun status(s: String) { onStatus(s); diag.add("Kestrel: $s") }

    /** Se conecta a [address] en cuanto el escaneo la vea. No hace nada si ya está en eso. */
    fun connect(address: String) {
        if (mac == address && phase != Phase.IDLE && phase != Phase.FAILED) return
        val known = device?.takeIf { it.address == address }
        disconnect()
        mac = address; device = known
        if (known != null) open(known) else search()
    }

    fun disconnect() {
        phase = Phase.IDLE
        closeGatt()
    }

    /** El escaneo vio una Kestrel. */
    fun onSeen(d: BluetoothDevice) {
        if (d.address != mac) return
        device = d
        if (phase == Phase.SEARCHING) open(d)
    }

    /** Libera la vinculación privada para que otro teléfono (por ejemplo la app LiNK) pueda conectarse. */
    fun releasePrivacy() {
        val g = gatt
        if (g == null || g.services.isEmpty()) { status("Conectá la Kestrel primero"); return }
        if (pin().length != 4) { status("Falta el PIN de la Kestrel"); return }
        val before = phase
        phase = Phase.RELEASING
        sendLink(g, Link.releasePrivacy(pin()), "libera vinculación")
        handler.postDelayed({ if (g === gatt && phase == Phase.RELEASING) { phase = before; status("La Kestrel no contestó al liberar") } }, 8000)
    }

    private fun closeGatt() {
        handler.removeCallbacksAndMessages(null)
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        gatt = null; handshake = null; ops.clear(); current = null
    }

    private fun search() {
        phase = Phase.SEARCHING
        status("Buscando la Kestrel…")
        handler.postDelayed({
            if (phase == Phase.SEARCHING) status("No se ve la Kestrel. Revisá que esté prendida, con Bluetooth en ON, y que la app Kestrel LiNK esté cerrada")
        }, 15_000)
    }

    private fun open(d: BluetoothDevice) {
        closeGatt()
        phase = Phase.CONNECTING
        gotData = false; asm = HdlcAssembler()
        status("Conectando…")
        val g = try { d.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE) } catch (e: SecurityException) { null }
        gatt = g
        if (g == null) { phase = Phase.FAILED; status("Android no dejó abrir la conexión: revisá el permiso de Bluetooth"); return }
        handler.postDelayed({ if (g === gatt && phase == Phase.CONNECTING) lost("la conexión tardó demasiado") }, 35_000)
    }

    /** Cierra y en 5 s vuelve a buscarla: se reconecta cuando el escaneo la ve de nuevo. */
    private fun lost(why: String) {
        closeGatt()
        phase = Phase.CONNECTING
        status("Se cortó ($why), reintentando…")
        handler.postDelayed({ search() }, 5000)
    }

    private fun fail(msg: String) { phase = Phase.FAILED; status(msg) }

    // ---- cola de operaciones GATT (Android solo admite una a la vez) ----
    private fun enqueue(label: String, op: () -> Boolean) { ops.addLast(Op(label, op)); next() }

    private fun next() {
        while (current == null) {
            val op = ops.removeFirstOrNull() ?: return
            current = op
            if (!op.run()) { diag.add("No se pudo iniciar: ${op.label}"); current = null; continue }
            handler.postDelayed({ if (current === op) lost("no contestó a: ${op.label}") }, 20_000)
        }
    }

    private fun done(st: Int) {
        val op = current ?: return
        if (st != BluetoothGatt.GATT_SUCCESS) diag.add("Error $st en: ${op.label}")
        current = null
        next()
    }

    private fun write(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray): Boolean {
        val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, v, type) == BluetoothGatt.GATT_SUCCESS
        else { @Suppress("DEPRECATION") run { c.writeType = type; c.value = v; g.writeCharacteristic(c) } }
    }

    private fun writeDesc(g: BluetoothGatt, d: BluetoothGattDescriptor, v: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == BluetoothGatt.GATT_SUCCESS
        else { @Suppress("DEPRECATION") run { d.value = v; g.writeDescriptor(d) } }

    private fun char(g: BluetoothGatt, service: String, char: String) = g.getService(uuid(service))?.getCharacteristic(uuid(char))

    private fun subscribe(g: BluetoothGatt, service: String, char: String, indicate: Boolean, label: String) = enqueue("activar $label") {
        val c = char(g, service, char) ?: return@enqueue false
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(uuid(Kestrel.CCCD)) ?: return@enqueue false
        writeDesc(g, d, if (indicate) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
    }

    private fun sendLink(g: BluetoothGatt, packet: ByteArray, label: String) {
        for (chunk in Link.chunks(Hdlc.encode(packet), 20)) enqueue(label) {
            val c = char(g, Kestrel.MASS_SERVICE, Kestrel.MASS_C2P) ?: return@enqueue false
            write(g, c, chunk)
        }
    }

    // ---- pasos de la conexión ----
    private fun onServices(g: BluetoothGatt, st: Int) {
        if (st != BluetoothGatt.GATT_SUCCESS) { lost("error $st al leer servicios"); return }
        if (g.getService(uuid(Kestrel.SERVICE)) == null) { fail("El equipo elegido no es una Kestrel serie 5000"); return }
        phase = Phase.HANDSHAKE
        if (g.getService(uuid(Kestrel.MASS_SERVICE)) == null) { startStreaming(g, "sin canal de comandos"); return }
        val hs = PrivacyHandshake(pin(), hostPin())
        handshake = hs
        subscribe(g, Kestrel.MASS_SERVICE, Kestrel.MASS_P2C, true, "respuestas")
        apply(g, hs.start())
        handler.postDelayed({ if (g === gatt && handshake === hs) apply(g, hs.timeout()) }, 15_000)
    }

    private fun apply(g: BluetoothGatt, actions: List<PrivacyHandshake.Action>) = actions.forEach { a ->
        when (a) {
            is PrivacyHandshake.Action.Send -> { diag.add("App: ${a.label}"); sendLink(g, a.packet, a.label) }
            is PrivacyHandshake.Action.Ready -> startStreaming(g, a.note)
            PrivacyHandshake.Action.NeedPin -> fail("La Kestrel pide PIN: cargalo en Ajustes, o apagá Privacy PIN en la Kestrel")
            PrivacyHandshake.Action.Rejected -> fail("La Kestrel rechazó el PIN: revisalo en Ajustes, o apagá Privacy PIN en la Kestrel")
        }
    }

    private fun startStreaming(g: BluetoothGatt, note: String) {
        phase = Phase.STREAMING
        diag.add("Modo privado: $note")
        status("Conectada, esperando datos…")
        subscribe(g, Kestrel.SERVICE, Kestrel.SENSOR_MEASUREMENTS, false, "mediciones")
        subscribe(g, Kestrel.SERVICE, Kestrel.DERIVED_3, false, "Delta T")
        if (setRate()) enqueue("pedir datos cada 2 s") {
            val c = char(g, Kestrel.SERVICE, Kestrel.SETTINGS) ?: return@enqueue false
            write(g, c, Kestrel.settingsTransmissionRate(2))
        }
        lastDataMs = SystemClock.elapsedRealtime()
        handler.postDelayed({ poll(g) }, 5000)
    }

    /** Las mediciones también se pueden leer: se usa cuando los avisos automáticos no llegan. */
    private fun poll(g: BluetoothGatt) {
        if (g !== gatt || phase != Phase.STREAMING) return
        if (SystemClock.elapsedRealtime() - lastDataMs > 8000 && current == null) {
            diag.add("No llegan datos solos: se leen a pedido")
            for ((id, label) in listOf(Kestrel.SENSOR_MEASUREMENTS to "leer mediciones", Kestrel.DERIVED_3 to "leer Delta T")) enqueue(label) {
                char(g, Kestrel.SERVICE, id)?.let { g.readCharacteristic(it) } ?: false
            }
        }
        handler.postDelayed({ poll(g) }, 5000)
    }

    private fun onLink(g: BluetoothGatt, p: LinkPacket) {
        diag.add("Kestrel responde: " + when (p) {
            is LinkPacket.Ack -> "acepta ${p.command}"
            is LinkPacket.Nack -> "rechaza ${p.command}, motivo ${p.reason}"
            is LinkPacket.Command -> "comando ${p.command}"
            is LinkPacket.Data -> "datos (${p.data.size} bytes)"
            is LinkPacket.Other -> "paquete tipo ${p.type}"
        })
        if (phase == Phase.RELEASING) when {
            p is LinkPacket.Ack && p.command == Link.CMD_AUTH_PRIVACY -> { disconnect(); status("Kestrel liberada") }
            p is LinkPacket.Nack && p.command == Link.CMD_AUTH_PRIVACY -> { phase = Phase.STREAMING; status("No se pudo liberar (PIN incorrecto)") }
        } else handshake?.let { apply(g, it.on(p)) }
    }

    private fun onValue(g: BluetoothGatt, id: UUID, v: ByteArray) {
        when (id) {
            uuid(Kestrel.MASS_P2C) -> asm.feed(v).forEach { f -> Link.parse(f)?.let { onLink(g, it) } }
            uuid(Kestrel.SENSOR_MEASUREMENTS) -> Kestrel.parseSensors(v)?.let { s ->
                lastDataMs = SystemClock.elapsedRealtime()
                if (!gotData && phase == Phase.STREAMING) {
                    gotData = true
                    status(if (s.windMs == null && s.tempC == null) "Conectada, pero la Kestrel no manda valores válidos" else "Conectada")
                }
                onSensors(s)
            }
            uuid(Kestrel.DERIVED_3) -> onDeltaT(Kestrel.parseDeltaT(v))
        }
    }

    private val cb = object : BluetoothGattCallback() {
        /** Pasa al hilo principal y descarta avisos de conexiones ya cerradas. */
        private fun main(g: BluetoothGatt, block: () -> Unit) { handler.post { if (g === gatt) block() } }

        override fun onConnectionStateChange(g: BluetoothGatt, st: Int, newState: Int) = main(g) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                status("Leyendo servicios…")
                // Algunos teléfonos fallan si se piden los servicios en el mismo instante de conectar.
                handler.postDelayed({ if (g === gatt && !g.discoverServices()) lost("no se pudieron pedir los servicios") }, 600)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (phase == Phase.FAILED) { diag.add("Desconectada (código $st)"); closeGatt() }
                else lost("código $st")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, st: Int) = main(g) { onServices(g, st) }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, st: Int) = main(g) { done(st) }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, st: Int) = main(g) { done(st) }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, st: Int) = main(g) {
            if (st == BluetoothGatt.GATT_SUCCESS) onValue(g, c.uuid, value)
            done(st)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) =
            main(g) { onValue(g, c.uuid, value) }

        @Deprecated("API < 33")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, st: Int) {
            if (Build.VERSION.SDK_INT >= 33) return
            @Suppress("DEPRECATION") val v = c.value?.copyOf()
            main(g) { if (st == BluetoothGatt.GATT_SUCCESS && v != null) onValue(g, c.uuid, v); done(st) }
        }

        @Deprecated("API < 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return
            @Suppress("DEPRECATION") val v = c.value?.copyOf() ?: return
            main(g) { onValue(g, c.uuid, v) }
        }
    }
}
