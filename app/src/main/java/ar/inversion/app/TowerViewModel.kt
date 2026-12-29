package ar.inversion.app

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import ar.inversion.core.Job
import ar.inversion.core.JobEvent
import ar.inversion.core.JobSample
import ar.inversion.core.Pause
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
    /** Grados respecto del norte magnético, desde donde sopla. */
    val directionDeg: Int? = null,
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
    val diag = Diagnostics()
    /** Otros equipos Bluetooth con nombre, por si la Kestrel no se reconoce sola. */
    val others = mutableStateMapOf<String, SeenKestrel>()
    private val seenMacs = HashSet<String>()
    var permissionsAsked = false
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

    // ---------- Trabajos ----------
    private val jobStore = JobStore(app)
    private val gps = Gps(app)
    val jobs = mutableStateListOf<Job>().apply { addAll(jobStore.all()) }
    /** Trabajo en curso (sin fin), si hay. */
    var job by mutableStateOf<Job?>(jobs.firstOrNull { !it.finished })
        private set
    private var lastSampleMs = 0L
    private val sampleEveryMs = 60_000L

    private fun putJob(j: Job) {
        job = if (j.finished) null else j
        val i = jobs.indexOfFirst { it.id == j.id }
        if (i >= 0) jobs[i] = j else jobs.add(0, j)
        jobStore.save(j)
    }

    fun startJob(client: String, field: String, plannedHa: Double?) {
        if (job != null) return
        val now = System.currentTimeMillis()
        val loc = gps.fresh()
        val id = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(java.time.LocalDateTime.now())
        putJob(Job(id = id, client = client.trim(), field = field.trim(), plannedHa = plannedHa, startMs = now,
            lat = loc?.latitude, lon = loc?.longitude, demo = demo != null,
            events = listOf(JobEvent(now, "Inicio del trabajo", verdict?.level))))
        gps.start()
        lastSampleMs = 0L; recordSample(now)
    }

    fun pauseJob(reason: String) {
        val j = job ?: return
        if (j.paused) return
        val now = System.currentTimeMillis()
        recordSample(now)
        putJob(job!!.copy(pauses = j.pauses + Pause(now, null, reason), events = job!!.events + JobEvent(now, "Pausa: $reason", verdict?.level)))
    }

    fun resumeJob() {
        val j = job ?: return
        if (!j.paused) return
        val now = System.currentTimeMillis()
        val ps = j.pauses.toMutableList(); ps[ps.lastIndex] = ps.last().copy(endMs = now)
        putJob(j.copy(pauses = ps, events = j.events + JobEvent(now, "Reanuda", verdict?.level)))
        recordSample(now)
    }

    fun finishJob(doneHa: Double?, notes: String) {
        if (job == null) return
        val now = System.currentTimeMillis()
        recordSample(now)
        val j = job!!
        val ps = j.pauses.toMutableList()
        if (j.paused) ps[ps.lastIndex] = ps.last().copy(endMs = now)
        putJob(j.copy(endMs = now, doneHa = doneHa, notes = notes.trim(), pauses = ps,
            events = j.events + JobEvent(now, "Fin del trabajo", verdict?.level)))
        gps.stop()
    }

    fun updateJob(j: Job) = putJob(j)

    fun deleteJob(id: String) {
        if (job?.id == id) { job = null; gps.stop() }
        jobs.removeAll { it.id == id }; jobStore.delete(id)
    }

    private fun recordSample(now: Long) {
        val j = job ?: return
        val loc = gps.fresh()
        val v = verdict
        val kFresh = now - kestrel.lastMs <= thresholds.sensorTimeoutSec * 1000L
        val s = JobSample(now, v?.level, !j.paused, temps, v?.gradient,
            if (kFresh) kestrel.windKmh else null, if (kFresh) currentDeltaT() else null,
            if (kFresh) kestrel.tempC else null, if (kFresh) kestrel.humidity else null,
            loc?.latitude, loc?.longitude)
        putJob(j.copy(samples = j.samples + s, demo = j.demo || demo != null,
            lat = j.lat ?: loc?.latitude, lon = j.lon ?: loc?.longitude))
        lastSampleMs = now
    }

    private fun currentDeltaT(): Double? = kestrel.deltaT ?: run {
        val t = kestrel.tempC; val h = kestrel.humidity
        if (t != null && h != null) Psychro.deltaT(t, h) else null
    }

    private val scanner = SensorScanner(app,
        onSensor = { mac, name, rssi, r -> onReading(mac, name, rssi, r) },
        onKestrel = { d, name, rssi ->
            if (kestrels[d.address] == null) diag.add("Se ve una Kestrel: ${name ?: "sin nombre"} ($rssi dBm)")
            seenMacs.add(d.address)
            kestrels[d.address] = SeenKestrel(d.address, name ?: kestrels[d.address]?.name, rssi)
            others.remove(d.address)
            tellClient(d)
        },
        onOther = { d, name, rssi ->
            seenMacs.add(d.address)
            if (name != null && kestrels[d.address] == null && others[d.address]?.rssi != rssi) others[d.address] = SeenKestrel(d.address, name, rssi)
            tellClient(d)
        },
        onError = { scanError = it }, diag = diag)

    private fun tellClient(d: BluetoothDevice) = kestrelClient.onSeen(d)

    /** Si el usuario apaga y prende el Bluetooth, hay que volver a buscar y conectar. */
    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> startBluetooth()
                BluetoothAdapter.STATE_TURNING_OFF -> { stopBluetooth(); scanError = "Activá el Bluetooth" }
            }
        }
    }

    private val kestrelClient: KestrelClient = KestrelClient(app,
        pin = { prefs.kestrelPin }, hostPin = { prefs.hostPin }, setRate = { prefs.setKestrelRate },
        onStatus = { kestrelStatus = it },
        onSensors = { s ->
            if (demo == null) kestrel =kestrel.copy(windKmh = s.windKmh, tempC = s.tempC, humidity = s.humidityPct, directionDeg = s.directionDeg, lastMs = System.currentTimeMillis())
        },
        onDeltaT = { dt -> if (demo == null) kestrel =kestrel.copy(deltaT = dt, lastMs = System.currentTimeMillis()) },
        diag = diag)

    init {
        app.registerReceiver(btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        if (job != null) gps.start()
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
        if (prev == null) diag.add("Se ve un sensor de torre: ${name ?: "sin nombre"} ($rssi dBm)")
        sensors[mac] = SeenSensor(mac, name ?: prev?.name, r.temperatureC ?: prev?.tempC, r.humidityPct ?: prev?.humidity,
            r.batteryPct ?: prev?.battery, rssi, System.currentTimeMillis(), r.packetId)
        val idx = assigned.indexOf(mac)
        val c = cal
        if (c != null && idx >= 0 && r.temperatureC != null &&
            // Los SwitchBot no numeran los paquetes: se promedian todos.
            (r.packetId == null || lastPid[mac] != r.packetId)) c.add(idx, r.temperatureC!!)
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

    /** Corta y vuelve a conectar desde cero. */
    fun reconnectKestrel() {
        scanner.stop(); kestrelClient.disconnect(); startBluetooth()
    }

    fun diagnosticReport(): String = diag.report(listOf(
        "App: ${BuildConfig.VERSION_NAME}",
        "Estado: $kestrelStatus",
        "Aviso: ${scanError ?: "ninguno"}",
        "Kestrel elegida: ${if (kestrelMac == null) "no" else "sí"}, PIN cargado: ${if (prefs.kestrelPin.length == 4) "sí" else "no"}",
        "Kestrel a la vista: ${kestrels.size}, equipos Bluetooth en total: ${seenMacs.size + sensors.size}",
        "Sensores de torre a la vista: ${sensors.size}, asignados: ${assigned.count { it != null }}",
        "Modo demo: ${if (demo == null) "apagado" else "prendido"}"))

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
            kestrel = KestrelData(sc[3] + n(1.0), sc[5] + n(0.1), sc[6] + n(1.0), sc[4] + n(0.2), now, 225 + n(16.0).toInt())
        }
        if (demo == null) temps = assigned.mapIndexed { i, mac ->
            val s = mac?.let { sensors[it] }
            if (s?.tempC == null || now - s.lastSeenMs > timeout) null else s.tempC + offsets[i]
        }

        val kFresh = now - kestrel.lastMs <= timeout
        // Si la Kestrel dejó de mandar, no dejar en pantalla valores viejos.
        if (!kFresh && kestrel.lastMs > 0) kestrel = KestrelData()
        val wind = if (kFresh) kestrel.windKmh else null
        // Delta T: el de la Kestrel; si no llega, calculado con su temperatura y humedad.
        val dt = if (!kFresh) null else currentDeltaT()

        val lt = LocalTime.now()
        val v = evaluator.evaluate(Snapshot(now / 1000, lt.hour * 60 + lt.minute, temps, wind, dt))
        val prev = verdict?.level
        verdict = v
        history.add(v.gradient); while (history.size > 300) history.removeAt(0)

        if (prev != v.level) {
            job?.let { j -> putJob(j.copy(events = j.events + JobEvent(now, v.reasons.first(), v.level))) }
            log.add(0, LogEntry(lt.format(DateTimeFormatter.ofPattern("HH:mm")), v.level, v.reasons.first()))
            while (log.size > 50) log.removeAt(log.size - 1)
            if (v.level == Level.STOP) { alarmActive = true; alarm.ring(); lastAlarmMs = now }
            else if (v.level == Level.WARN && prev == Level.OK) alarm.warnBeep()
            if (v.level != Level.STOP) alarmActive = false
        } else if (v.level == Level.STOP && alarmActive && now - lastAlarmMs > 30_000) {
            alarm.ring(); lastAlarmMs = now
        }
        if (job != null && now - lastSampleMs >= sampleEveryMs) recordSample(now)
    }

    override fun onCleared() { getApplication<Application>().unregisterReceiver(btReceiver); stopBluetooth(); gps.stop(); alarm.release() }
}
