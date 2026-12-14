package ar.inversion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JobTest {
    private val t0 = 1_765_368_000_000L // 2025-12-10 12:00 UTC
    private fun sample(min: Int, level: Level, applying: Boolean = true, wind: Double = 10.0) =
        JobSample(t0 + min * 60_000L, level, applying, listOf(20.0, 20.1, 20.2), 0.2, wind, 4.0, 25.0, 50.0, -31.4, -64.2)

    private val job = Job(
        id = "x", client = "Pérez; Hnos", field = "Lote 3", plannedHa = 40.0, doneHa = 38.5, zone = "America/Argentina/Cordoba",
        startMs = t0, endMs = t0 + 60 * 60_000L,
        pauses = listOf(Pause(t0 + 20 * 60_000L, t0 + 30 * 60_000L, "Recarga / baterías")),
        samples = listOf(sample(0, Level.OK, wind = 8.0), sample(1, Level.WARN, wind = 12.0), sample(20, Level.STOP, applying = false, wind = 30.0)),
    )

    @Test fun tiempos() {
        assertEquals(60L, JobCsv.minutes(job.totalMs(0)))
        assertEquals(10L, JobCsv.minutes(job.pausedMs(0)))
        assertEquals(50L, JobCsv.minutes(job.workMs(0)))
    }

    @Test fun resumenIgnoraPausas() {
        val s = JobSummary.of(job)
        assertEquals(2, s.samples)
        assertEquals(8.0, s.windMin); assertEquals(12.0, s.windMax)
        assertEquals(1, s.minutesOk); assertEquals(1, s.minutesWarn); assertEquals(0, s.minutesStop)
    }

    @Test fun csvConHoraLocalYUtc() {
        val csv = JobCsv.write(job, listOf(0.5, 2.5, 5.0))
        assertTrue(csv.contains("Cliente;\"Pérez; Hnos\""))
        assertTrue(csv.contains("Inicio (local);2025-12-10 09:00:00"))
        assertTrue(csv.contains("Inicio (UTC);2025-12-10T12:00:00Z"))
        assertTrue(csv.contains("Hectareas realizadas;38,50"))
        assertTrue(csv.contains("2025-12-10 09:01:00;2025-12-10T12:01:00Z;aplicando;1;PRECAUCION;12,0"))
        assertTrue(csv.contains(";pausa;0;FRENAR;"))
    }
}
