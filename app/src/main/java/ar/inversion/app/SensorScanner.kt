package ar.inversion.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import androidx.core.location.LocationManagerCompat
import ar.inversion.core.BtHome
import ar.inversion.core.BtHomeReading
import ar.inversion.core.Kestrel
import ar.inversion.core.SwitchBot
import java.util.UUID

/**
 * Escaneo BLE: escucha los anuncios de los SwitchBot W3400010 y de los sensores BTHome
 * (Xiaomi con firmware pvvx), y detecta Kestrel cercanas. No se conecta a los sensores.
 */
@SuppressLint("MissingPermission")
class SensorScanner(
    private val ctx: Context,
    private val onSensor: (mac: String, name: String?, rssi: Int, r: BtHomeReading) -> Unit,
    private val onKestrel: (device: BluetoothDevice, name: String?, rssi: Int) -> Unit,
    private val onOther: (device: BluetoothDevice, name: String?, rssi: Int) -> Unit,
    private val onError: (String) -> Unit,
    private val diag: Diagnostics,
) {
    private val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val handler = Handler(Looper.getMainLooper())
    private val bthUuid = ParcelUuid(UUID.fromString(BtHome.SERVICE_UUID))
    private val switchBotUuid = ParcelUuid(UUID.fromString(SwitchBot.SERVICE_UUID))
    private val switchBots = HashSet<String>()
    private val kestrelUuid = ParcelUuid(UUID.fromString(Kestrel.SERVICE))
    private var running = false

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { handle(it) }
        override fun onScanFailed(errorCode: Int) {
            diag.add("Falló la búsqueda Bluetooth (código $errorCode)")
            onError("Falló la búsqueda Bluetooth (código $errorCode). Apagá y prendé el Bluetooth.")
        }
    }

    private fun handle(r: ScanResult) {
        val rec = r.scanRecord ?: return
        val name = rec.deviceName
        rec.getServiceData(bthUuid)?.let { data ->
            BtHome.parse(data)?.let { onSensor(r.device.address, name, r.rssi, it) }
            return
        }
        val sbService = rec.getServiceData(switchBotUuid)
        // El modelo viene en la respuesta de escaneo, que a veces se pierde: se recuerda por MAC.
        if (SwitchBot.isOutdoorMeter(sbService)) switchBots.add(r.device.address)
        if (r.device.address in switchBots) {
            SwitchBot.parse(rec.getManufacturerSpecificData(SwitchBot.COMPANY_ID), sbService)
                // Todos anuncian el mismo nombre: se distinguen por el final de la MAC.
                ?.let { onSensor(r.device.address, "SwitchBot ${r.device.address.takeLast(5)}", r.rssi, it) }
            return
        }
        val isKestrel = Kestrel.looksLike(name,
            hasService = rec.serviceUuids?.contains(kestrelUuid) == true,
            hasCompanyId = rec.getManufacturerSpecificData(Kestrel.COMPANY_ID) != null)
        if (isKestrel) onKestrel(r.device, name, r.rssi) else onOther(r.device, name, r.rssi)
    }

    // Android baja la prioridad de un escaneo que dura más de 30 min: lo reiniciamos cada 25.
    private val restart = object : Runnable {
        override fun run() {
            if (!running) return
            stopInternal(); startInternal()
            handler.postDelayed(this, 25 * 60 * 1000L)
        }
    }

    /** Hasta Android 11 el sistema no entrega ningún equipo, y no avisa, si la Ubicación está apagada. */
    fun locationBlocksScan(): Boolean = Build.VERSION.SDK_INT < 31 &&
        !LocationManagerCompat.isLocationEnabled(ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager)

    fun start() {
        if (adapter == null || !adapter.isEnabled) { stop(); diag.add("Bluetooth apagado"); onError("Activá el Bluetooth"); return }
        if (locationBlocksScan()) onError("Activá la Ubicación del teléfono: sin eso Android no muestra los equipos Bluetooth")
        if (running) return
        running = true
        startInternal()
        handler.postDelayed(restart, 25 * 60 * 1000L)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(restart)
        stopInternal()
    }

    private fun startInternal() {
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setReportDelay(0)
            .build()
        try {
            val s = adapter?.bluetoothLeScanner
            if (s == null) { running = false; diag.add("El Bluetooth no está listo"); return }
            s.startScan(null, settings, callback)
            diag.add("Buscando equipos")
        } catch (e: SecurityException) { running = false; diag.add("Sin permiso para buscar"); onError("Faltan permisos de Bluetooth") }
    }

    private fun stopInternal() {
        try { adapter?.bluetoothLeScanner?.stopScan(callback) } catch (_: Exception) {}
    }
}
