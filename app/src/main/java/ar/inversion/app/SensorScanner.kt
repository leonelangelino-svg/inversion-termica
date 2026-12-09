package ar.inversion.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import ar.inversion.core.BtHome
import ar.inversion.core.BtHomeReading
import ar.inversion.core.Kestrel
import java.util.UUID

/**
 * Escaneo BLE pasivo: escucha los anuncios BTHome de los Xiaomi (firmware pvvx)
 * y detecta Kestrel cercanas. No se conecta a los Xiaomi.
 */
@SuppressLint("MissingPermission")
class SensorScanner(
    ctx: Context,
    private val onBtHome: (mac: String, name: String?, rssi: Int, r: BtHomeReading) -> Unit,
    private val onKestrel: (mac: String, name: String?, rssi: Int) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val handler = Handler(Looper.getMainLooper())
    private val bthUuid = ParcelUuid(UUID.fromString(BtHome.SERVICE_UUID))
    private val kestrelUuid = ParcelUuid(UUID.fromString(Kestrel.SERVICE))
    private var running = false

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { handle(it) }
        override fun onScanFailed(errorCode: Int) { onError("Falló el escaneo Bluetooth (código $errorCode)") }
    }

    private fun handle(r: ScanResult) {
        val rec = r.scanRecord ?: return
        val mac = r.device.address
        val name = rec.deviceName
        rec.getServiceData(bthUuid)?.let { data ->
            BtHome.parse(data)?.let { onBtHome(mac, name, r.rssi, it) }
            return
        }
        val isKestrel = rec.serviceUuids?.contains(kestrelUuid) == true ||
            (name != null && Kestrel.NAME_PREFIXES.any { name.startsWith(it) })
        if (isKestrel) onKestrel(mac, name, r.rssi)
    }

    // Android baja la prioridad de un escaneo que dura más de 30 min: lo reiniciamos cada 25.
    private val restart = object : Runnable {
        override fun run() {
            if (!running) return
            stopInternal(); startInternal()
            handler.postDelayed(this, 25 * 60 * 1000L)
        }
    }

    fun start() {
        if (running) return
        if (adapter == null || !adapter.isEnabled) { onError("Activá el Bluetooth"); return }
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
        try { adapter?.bluetoothLeScanner?.startScan(null, settings, callback) }
        catch (e: SecurityException) { onError("Faltan permisos de Bluetooth") }
    }

    private fun stopInternal() {
        try { adapter?.bluetoothLeScanner?.stopScan(callback) } catch (_: Exception) {}
    }
}
