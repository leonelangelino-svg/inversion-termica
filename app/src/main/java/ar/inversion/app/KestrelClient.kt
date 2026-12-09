package ar.inversion.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import ar.inversion.core.Hdlc
import ar.inversion.core.HdlcAssembler
import ar.inversion.core.Kestrel
import ar.inversion.core.Link
import ar.inversion.core.LinkPacket
import java.util.UUID

/**
 * Conexión a la Kestrel 5500 por LiNK (BLE). Flujo:
 * 1. Conecta y descubre servicios.
 * 2. Activa indicaciones del canal Mass Transfer y pregunta si el modo privado está activo (comando 129).
 * 3. Si está activo, se autentica con el PIN de la Kestrel y el de esta app (comando 130).
 * 4. Se suscribe a las mediciones (sensores y Delta T) y pide que las mande cada 2 s.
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
) {
    private enum class Phase { IDLE, CONNECTING, AWAIT_PRIVACY, AWAIT_AUTH, AWAIT_RELEASE, STREAMING, FAILED }

    private val handler = Handler(Looper.getMainLooper())
    private val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private var gatt: BluetoothGatt? = null
    private var mac: String? = null
    private var phase = Phase.IDLE
    private var wanted = false
    private val asm = HdlcAssembler()
    private val ops = ArrayDeque<() -> Boolean>()
    private var busy = false

    private fun uuid(s: String) = UUID.fromString(s)

    fun connect(address: String) {
        if (mac == address && phase != Phase.IDLE && phase != Phase.FAILED) return
        disconnect()
        mac = address; wanted = true
        open()
    }

    fun disconnect() {
        wanted = false
        handler.removeCallbacksAndMessages(null)
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        gatt = null; phase = Phase.IDLE; ops.clear(); busy = false
    }

    /** Libera la vinculación privada para que otro teléfono (por ejemplo la app LiNK) pueda conectarse. */
    fun releasePrivacy() {
        val g = gatt ?: run { onStatus("Conectá la Kestrel primero"); return }
        if (pin().length != 4) { onStatus("Falta el PIN de la Kestrel"); return }
        phase = Phase.AWAIT_RELEASE
        sendLink(g, Link.releasePrivacy(pin()))
    }

    private fun open() {
        val a = mac ?: return
        val dev: BluetoothDevice = try { adapter.getRemoteDevice(a) } catch (e: Exception) { onStatus("Dirección inválida"); return }
        phase = Phase.CONNECTING
        onStatus("Conectando…")
        gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
    }

    private fun retryLater() {
        if (!wanted) return
        handler.postDelayed({ if (wanted) { try { gatt?.close() } catch (_: Exception) {}; gatt = null; open() } }, 5000)
    }

    // ---- cola de operaciones GATT (Android solo admite una a la vez) ----
    private fun enqueue(op: () -> Boolean) { synchronized(ops) { ops.addLast(op) }; next() }

    private fun next() {
        val op = synchronized(ops) {
            if (busy) return
            ops.removeFirstOrNull()?.also { busy = true }
        } ?: return
        if (!op()) { busy = false; next() }
    }

    private fun done() { busy = false; next() }

    private fun write(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray, type: Int): Boolean =
        if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, v, type) == BluetoothGatt.GATT_SUCCESS
        else { @Suppress("DEPRECATION") run { c.writeType = type; c.value = v; g.writeCharacteristic(c) } }

    private fun writeDesc(g: BluetoothGatt, d: BluetoothGattDescriptor, v: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == BluetoothGatt.GATT_SUCCESS
        else { @Suppress("DEPRECATION") run { d.value = v; g.writeDescriptor(d) } }

    private fun subscribe(g: BluetoothGatt, service: String, char: String, indicate: Boolean) = enqueue {
        val c = g.getService(uuid(service))?.getCharacteristic(uuid(char)) ?: return@enqueue false
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(uuid(Kestrel.CCCD)) ?: return@enqueue false
        writeDesc(g, d, if (indicate) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
    }

    private fun sendLink(g: BluetoothGatt, packet: ByteArray) {
        for (chunk in Link.chunks(Hdlc.encode(packet), 20)) enqueue {
            val c = g.getService(uuid(Kestrel.MASS_SERVICE))?.getCharacteristic(uuid(Kestrel.MASS_C2P)) ?: return@enqueue false
            write(g, c, chunk, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        }
    }

    private fun startStreaming(g: BluetoothGatt) {
        phase = Phase.STREAMING
        subscribe(g, Kestrel.SERVICE, Kestrel.SENSOR_MEASUREMENTS, false)
        subscribe(g, Kestrel.SERVICE, Kestrel.DERIVED_3, false)
        if (setRate()) enqueue {
            val c = g.getService(uuid(Kestrel.SERVICE))?.getCharacteristic(uuid(Kestrel.SETTINGS)) ?: return@enqueue false
            write(g, c, Kestrel.settingsTransmissionRate(2), BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        }
        onStatus("Conectada")
    }

    private fun onLink(g: BluetoothGatt, p: LinkPacket) {
        when (phase) {
            Phase.AWAIT_PRIVACY -> when (p) {
                is LinkPacket.Data -> {
                    sendLink(g, Link.ack())
                    val on = p.data.isNotEmpty() && p.data[0].toInt() == 1
                    if (!on) startStreaming(g)
                    else if (pin().length != 4) { phase = Phase.FAILED; onStatus("La Kestrel pide PIN: cargalo en Ajustes") }
                    else { phase = Phase.AWAIT_AUTH; onStatus("Enviando PIN…"); sendLink(g, Link.authPrivacy(pin(), hostPin())) }
                }
                is LinkPacket.Nack -> startStreaming(g) // no soporta modo privado
                else -> {}
            }
            Phase.AWAIT_AUTH -> when (p) {
                is LinkPacket.Ack -> if (p.command == Link.CMD_AUTH_PRIVACY) startStreaming(g)
                is LinkPacket.Nack -> { phase = Phase.FAILED; wanted = false; onStatus("PIN rechazado por la Kestrel") }
                else -> {}
            }
            Phase.AWAIT_RELEASE -> when (p) {
                is LinkPacket.Ack -> { onStatus("Kestrel liberada"); disconnect() }
                is LinkPacket.Nack -> { phase = Phase.STREAMING; onStatus("No se pudo liberar (PIN incorrecto)") }
                else -> {}
            }
            else -> if (p is LinkPacket.Data) sendLink(g, Link.ack())
        }
    }

    private fun onValue(g: BluetoothGatt, id: UUID, v: ByteArray) {
        when (id) {
            uuid(Kestrel.MASS_P2C) -> asm.feed(v).forEach { f -> Link.parse(f)?.let { handler.post { onLink(g, it) } } }
            uuid(Kestrel.SENSOR_MEASUREMENTS) -> Kestrel.parseSensors(v)?.let { s -> handler.post { onSensors(s) } }
            uuid(Kestrel.DERIVED_3) -> { val dt = Kestrel.parseDeltaT(v); handler.post { onDeltaT(dt) } }
        }
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                handler.post { onStatus("Leyendo servicios…") }
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                synchronized(ops) { ops.clear(); busy = false }
                handler.post {
                    if (phase != Phase.FAILED) { phase = Phase.CONNECTING; if (wanted) onStatus("Desconectada, reintentando…") }
                    retryLater()
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            handler.post {
                if (g.getService(uuid(Kestrel.SERVICE)) == null) { onStatus("No parece una Kestrel 5000"); return@post }
                if (g.getService(uuid(Kestrel.MASS_SERVICE)) == null) { startStreaming(g); return@post }
                phase = Phase.AWAIT_PRIVACY
                subscribe(g, Kestrel.MASS_SERVICE, Kestrel.MASS_P2C, true)
                sendLink(g, Link.command(Link.CMD_GET_PRIVACY_STATUS))
                // Si no contesta en 6 s, seguimos sin autenticar.
                handler.postDelayed({ if (phase == Phase.AWAIT_PRIVACY) startStreaming(g) }, 6000)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = done()
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = done()

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) =
            onValue(g, c.uuid, value)

        @Deprecated("API < 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) @Suppress("DEPRECATION") onValue(g, c.uuid, c.value ?: return)
        }
    }
}
