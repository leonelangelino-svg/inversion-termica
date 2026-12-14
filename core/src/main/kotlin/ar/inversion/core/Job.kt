package ar.inversion.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Un trabajo de aplicación: cliente, lote, hectáreas, horarios y el clima medido durante el trabajo.
 *
 * Las horas se guardan como milisegundos UTC más la zona del teléfono, para poder cruzarlas después
 * con los registros de vuelo de DJI (SmartFarm / DJI Agriculture exportan fecha y hora de cada vuelo).
 */
data class Job(
    val id: String,
    val client: String,
    val field: String,
    val plannedHa: Double? = null,
    val doneHa: Double? = null,
    val notes: String = "",
    val zone: String = ZoneId.systemDefault().id,
    val startMs: Long,
    val endMs: Long? = null,
    val pauses: List<Pause> = emptyList(),
    val samples: List<JobSample> = emptyList(),
    val events: List<JobEvent> = emptyList(),
    val lat: Double? = null,
    val lon: Double? = null,
    val demo: Boolean = false,
) {
    val finished get() = endMs != null
    val paused get() = pauses.lastOrNull()?.endMs == null && pauses.isNotEmpty()

    fun pausedMs(now: Long) = pauses.sumOf { (it.endMs ?: endMs ?: now) - it.startMs }
    fun totalMs(now: Long) = (endMs ?: now) - startMs
    fun workMs(now: Long) = totalMs(now) - pausedMs(now)
}

data class Pause(val startMs: Long, val endMs: Long? = null, val reason: String = "")

/** Mensaje con hora: cambios del semáforo, pausas, reanudaciones. */
data class JobEvent(val ms: Long, val text: String, val level: Level? = null)

/** Una muestra del clima (cada minuto mientras dura el trabajo). */
data class JobSample(
    val ms: Long,
    val level: Level?,
    val applying: Boolean,           // false = en pausa
    val temps: List<Double?>,        // de abajo hacia arriba
    val gradient: Double?,
    val windKmh: Double?,
    val deltaT: Double?,
    val tempC: Double?,
    val humidity: Double?,
    val lat: Double? = null,
    val lon: Double? = null,
)

/** Resumen del clima durante el tiempo efectivo de aplicación (sin pausas). */
data class JobSummary(
    val samples: Int,
    val minutesOk: Int, val minutesWarn: Int, val minutesStop: Int,
    val windMin: Double?, val windMax: Double?, val windAvg: Double?,
    val dtMin: Double?, val dtMax: Double?,
    val tempMin: Double?, val tempMax: Double?,
    val humMin: Double?, val humMax: Double?,
    val gradMax: Double?,
) {
    companion object {
        fun of(job: Job): JobSummary {
            val s = job.samples.filter { it.applying }
            fun stat(sel: (JobSample) -> Double?) = s.mapNotNull(sel)
            val w = stat { it.windKmh }; val dt = stat { it.deltaT }; val t = stat { it.tempC }
            val h = stat { it.humidity }; val g = stat { it.gradient }
            return JobSummary(
                s.size,
                s.count { it.level == Level.OK }, s.count { it.level == Level.WARN }, s.count { it.level == Level.STOP },
                w.minOrNull(), w.maxOrNull(), if (w.isEmpty()) null else w.average(),
                dt.minOrNull(), dt.maxOrNull(), t.minOrNull(), t.maxOrNull(), h.minOrNull(), h.maxOrNull(), g.maxOrNull(),
            )
        }
    }
}

/**
 * Planilla CSV del trabajo, pensada para abrir en Excel en español (separador ";" y coma decimal)
 * y para cruzar con DJI: cada fila tiene la hora local y la hora UTC en formato ISO 8601.
 */
object JobCsv {
    private val es = Locale("es", "AR")
    private fun n(v: Double?, d: Int = 1) = v?.let { String.format(es, "%.${d}f", it) } ?: ""
    private fun q(s: String) = if (s.any { it == ';' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    fun local(ms: Long, zone: String): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(Instant.ofEpochMilli(ms).atZone(ZoneId.of(zone)))
    fun utc(ms: Long): String = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(ms))
    fun minutes(ms: Long) = ms / 60000

    fun levelName(l: Level?) = when (l) { Level.OK -> "APLICAR"; Level.WARN -> "PRECAUCION"; Level.STOP -> "FRENAR"; null -> "" }

    fun write(job: Job, heights: List<Double>, now: Long = System.currentTimeMillis()): String {
        val sb = StringBuilder()
        fun row(vararg c: String) { sb.append(c.joinToString(";") { q(it) }).append("\r\n") }
        val sum = JobSummary.of(job)
        row("Trabajo", job.id)
        row("Cliente", job.client)
        row("Lote", job.field)
        row("Hectareas previstas", n(job.plannedHa, 2))
        row("Hectareas realizadas", n(job.doneHa, 2))
        row("Inicio (local)", local(job.startMs, job.zone)); row("Inicio (UTC)", utc(job.startMs))
        row("Fin (local)", job.endMs?.let { local(it, job.zone) } ?: "en curso"); row("Fin (UTC)", job.endMs?.let { utc(it) } ?: "")
        row("Zona horaria", job.zone)
        row("Tiempo total (min)", minutes(job.totalMs(now)).toString())
        row("Tiempo en pausa (min)", minutes(job.pausedMs(now)).toString())
        row("Tiempo aplicando (min)", minutes(job.workMs(now)).toString())
        row("Latitud", n(job.lat, 6)); row("Longitud", n(job.lon, 6))
        row("Viento min/prom/max (km/h)", n(sum.windMin), n(sum.windAvg), n(sum.windMax))
        row("Delta T min/max", n(sum.dtMin), n(sum.dtMax))
        row("Temperatura min/max (C)", n(sum.tempMin), n(sum.tempMax))
        row("Humedad min/max (%)", n(sum.humMin, 0), n(sum.humMax, 0))
        row("Inversion maxima arriba-abajo (C)", n(sum.gradMax, 2))
        row("Minutos aplicando en verde/amarillo/rojo", sum.minutesOk.toString(), sum.minutesWarn.toString(), sum.minutesStop.toString())
        if (job.notes.isNotBlank()) row("Notas", job.notes)
        if (job.demo) row("ATENCION", "Contiene datos del modo demo (simulados)")
        row()
        row("Pausas")
        row("Inicio (local)", "Fin (local)", "Minutos", "Motivo")
        job.pauses.forEach { p ->
            row(local(p.startMs, job.zone), p.endMs?.let { local(it, job.zone) } ?: "", minutes((p.endMs ?: job.endMs ?: now) - p.startMs).toString(), p.reason)
        }
        row()
        row("Eventos")
        row("Hora (local)", "Estado", "Detalle")
        job.events.forEach { e -> row(local(e.ms, job.zone), levelName(e.level), e.text) }
        row()
        row("Clima minuto a minuto")
        val h = heights.map { n(it) + " m (C)" }
        row("Hora (local)", "Hora (UTC)", "Estado", "Aplicando", "Semaforo", "Viento (km/h)", "Delta T", "Temperatura (C)", "Humedad (%)",
            "Arriba-abajo (C)", h.getOrElse(0) { "Abajo (C)" }, h.getOrElse(1) { "Medio (C)" }, h.getOrElse(2) { "Arriba (C)" }, "Latitud", "Longitud")
        job.samples.forEach { s ->
            row(local(s.ms, job.zone), utc(s.ms), if (s.applying) "aplicando" else "pausa", if (s.applying) "1" else "0", levelName(s.level),
                n(s.windKmh), n(s.deltaT), n(s.tempC), n(s.humidity, 0), n(s.gradient, 2),
                n(s.temps.getOrNull(0), 2), n(s.temps.getOrNull(1), 2), n(s.temps.getOrNull(2), 2), n(s.lat, 6), n(s.lon, 6))
        }
        return sb.toString()
    }
}
