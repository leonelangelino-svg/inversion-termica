package ar.inversion.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ar.inversion.core.BtHomeReading
import ar.inversion.core.Calibration
import ar.inversion.core.Evaluator
import ar.inversion.core.Kestrel
import ar.inversion.core.Level
import ar.inversion.core.Psychro
import ar.inversion.core.Snapshot
import ar.inversion.core.Thresholds
import ar.inversion.core.Verdict
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class SeenSensor(
    val mac: String, val name: String?, val tempC: Double?, val humidity: Double?,
    val battery: Int?, val rssi: Int, val lastSeenMs: Long, val packetId: Int?,
)

data class SeenKestrel(val mac: String, val name: String?, val rssi: Int)

data class KestrelData(
    val windKmh: Double? = null, val tempC: Double? = null, val humidity: Double? = null,
    val deltaT: Double? = null, val lastMs: Long = 0,
)

data class LogEntry(val time: String, val level: Level, val text: String)

class TowerViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    private val alarm = Alarm(app)
    private val evaluator = Evaluator(prefs.thresholds)

    val sensors = mutableStateMapOf<String, SeenSensor>()
    val kestrels = mutableStateMapOf<String, SeenKestrel>()
    var assigned by mutableStateOf(prefs.sensorMacs)
    var offsets by mutableStateOf(prefs.offsets)
    var heights by mutableStateOf(prefs.heights)
    var kestrelMac by mutableStateOf(prefs.kestrelMac)
    var kestrelStatus by mutableStateOf("Sin Kestrel elegida")
    var kestrel by mutableStateOf(KestrelData())
    var verdict by mutableStateOf<Verdict?>(null)
    var temps by mutableStateOf<List<Double?>>(listOf(null, null, null))
    var scanError by mutableStateOf<String?>(null)
    var alarmActive by mutableStateOf(false)
    var thresholds by mutableStateOf(prefs.thresholds)
    var themeMode by mutableStateOf(prefs.themeMode)
    fun setTheme(m: Int) { themeMode = m; prefs.themeMode = m }

    /** Modo demo: 0 favorable, 1 precaución, 2 alerta; null = datos reales. */
    var demo by mutableStateOf<Int?>(null)
    fun selectDemo(d: Int?) { demo = d; evaluator.reset(); history.clear(); if (d == null) kestrel = KestrelData() }

    fun saveHeights(h: List<Double>) { heights = h; prefs.heights = h }
    val history = mutableStateListOf<Double?>()      // gradiente cada 2 s, últimos 10 min
    val log = mutableStateListOf<LogEntry>()

    // calibración
    var calibrating by mutableStateOf(false)
    var calProgress by mutableStateOf(0f)
    var calMessage by mutableStateOf<String?>(null)
    private var cal: Calibration? = null
    private var calStartMs = 0L
    private val calDurationMs = 10 * 60 * 1000L
    private val lastPid = HashMap<String, Int?>()

    private var lastAlarmMs = 0L

    private val scanner = SensorScanner(app,
        onBtHome = { mac, name, rssi, r -> onReading(mac, name, rssi, r) },
        onKestrel = { mac, name, rssi -> kestrels[mac] = SeenKestrel(mac, name, rssi) },
        onError = { scanError = it })

    private val kestrelClient = KestrelClient(app,
        pin = { prefs.kestrelPin }, hostPin = { prefs.hostPin }, setRate = { prefs.setKestrelRate },
        onStatus = { kestrelStatus = it },
        onSensors = { s ->
            if (demo == null) kestrel =kestrel.copy(windKmh = s.windKmh, tempC = s.tempC, humidity = s.humidityPct, lastMs = System.currentTimeMillis())
        },
        onDeltaT = { dt -> if (demo == null) kestrel =kestrel.copy(deltaT = dt, lastMs = System.currentTimeMillis()) })

    init {
        viewModelScope.launch {
            while (true) { tick(); delay(2000) }
        }
    }

    fun startBluetooth() {
        scanError = null
        scanner.start()
        kestrelMac?.let { kestrelClient.connect(it) }
    }

    fun stopBluetooth() { scanner.stop(); kestrelClient.disconnect() }

    private fun onReading(mac: String, name: String?, rssi: Int, r: BtHomeReading) {
        val prev = sensors[mac]
        sensors[mac] = SeenSensor(mac, name ?: prev?.name, r.temperatureC ?: prev?.tempC, r.humidityPct ?: prev?.humidity,
            r.batteryPct ?: prev?.battery, rssi, System.currentTimeMillis(), r.packetId)
        val idx = assigned.indexOf(mac)
        val c = cal
        if (c != null && idx >= 0 && r.temperatureC != null && lastPid[mac] != r.packetId) c.add(idx, r.temperatureC!!)
        lastPid[mac] = r.packetId
    }

    fun assign(heightIndex: Int, mac: String?) {
        val list = assigned.toMutableList()
        if (mac != null) list.replaceAll { if (it == mac) null else it }
        list[heightIndex] = mac
        assigned = list; prefs.sensorMacs = list
    }

    fun chooseKestrel(mac: String) {
        kestrelMac = mac; prefs.kestrelMac = mac
        kestrel = KestrelData()
        kestrelClient.connect(mac)
    }

    fun setKestrelPin(pin: String) { prefs.kestrelPin = pin; kestrelMac?.let { kestrelClient.disconnect(); kestrelClient.connect(it) } }
    fun releaseKestrel() = kestrelClient.releasePrivacy()

    fun updateThresholds(t: Thresholds) { thresholds = t; prefs.thresholds = t; evaluator.t = t }

    fun startCalibration() {
        if (assigned.any { it == null }) { calMessage = "Asigná los 3 sensores antes de calibrar"; return }
        cal = Calibration(3); calStartMs = System.currentTimeMillis(); calibrating = true; calProgress = 0f
        calMessage = "Calibrando: dejá los 3 sensores juntos, a la sombra, 10 minutos"
        lastPid.clear()
    }

    fun cancelCalibration() { cal = null; calibrating = false; calMessage = "Calibración cancelada" }

    fun resetCalibration() { offsets = DoubleArray(3); prefs.offsets = offsets; calMessage = "Correcciones borradas" }

    fun silence() { alarmActive = false }

    private fun tick() {
        val now = System.currentTimeMillis()
        val timeout = thresholds.sensorTimeoutSec * 1000L

        cal?.let { c ->
            calProgress = ((now - calStartMs).toFloat() / calDurationMs).coerceAtMost(1f)
            if (now - calStartMs >= calDurationMs) {
                val o = c.offsets()
                if (o == null) calMessage = "Calibración fallida: algún sensor no mandó datos"
                else { offsets = o; prefs.offsets = o; calMessage = "Calibración guardada: " + o.joinToString(", ") { "%+.2f °C".format(it) } }
                cal = null; calibrating = false; evaluator.reset()
            }
        }

        demo?.let { d ->
            val n = { s: Double -> (Math.random() - 0.5) * s }
            // abajo -> arriba, viento km/h, Delta T, temperatura y humedad de la Kestrel
            val sc = when (d) {
                0 -> listOf(24.6, 24.3, 24.0, 9.0, 5.0, 24.3, 55.0)
                1 -> listOf(26.3, 26.2, 26.3, 4.5, 9.0, 27.0, 43.0)
                else -> listOf(19.0, 19.7, 20.4, 2.5, 3.5, 20.0, 70.0)
            }
            temps = listOf(sc[0] + n(0.06), sc[1] + n(0.06), sc[2] + n(0.06))
            kestrel = KestrelData(sc[3] + n(1.0), sc[5] + n(0.1), sc[6] + n(1.0), sc[4] + n(0.2), now)
        }
        if (demo == null) temps = assigned.mapIndexed { i, mac ->
            val s = mac?.let { sensors[it] }
            if (s?.tempC == null || now - s.lastSeenMs > timeout) null else s.tempC + offsets[i]
        }

        val kFresh = now - kestrel.lastMs <= timeout
        val wind = if (kFresh) kestrel.windKmh else null
        // Delta T: el de la Kestrel; si no llega, calculado con su temperatura y humedad.
        val dt = if (!kFresh) null else kestrel.deltaT ?: run {
            val t = kestrel.tempC; val h = kestrel.humidity
            if (t != null && h != null) Psychro.deltaT(t, h) else null
        }

        val lt = LocalTime.now()
        val v = evaluator.evaluate(Snapshot(now / 1000, lt.hour * 60 + lt.minute, temps, wind, dt))
        val prev = verdict?.level
        verdict = v
        history.add(v.gradient); while (history.size > 300) history.removeAt(0)

        if (prev != v.level) {
            log.add(0, LogEntry(lt.format(DateTimeFormatter.ofPattern("HH:mm")), v.level, v.reasons.first()))
            while (log.size > 50) log.removeAt(log.size - 1)
            if (v.level == Level.STOP) { alarmActive = true; alarm.ring(); lastAlarmMs = now }
            else if (v.level == Level.WARN && prev == Level.OK) alarm.warnBeep()
            if (v.level != Level.STOP) alarmActive = false
        } else if (v.level == Level.STOP && alarmActive && now - lastAlarmMs > 30_000) {
            alarm.ring(); lastAlarmMs = now
        }
    }

    override fun onCleared() { stopBluetooth(); alarm.release() }
}
