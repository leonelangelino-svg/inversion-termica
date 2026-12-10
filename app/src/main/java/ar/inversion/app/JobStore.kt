package ar.inversion.app

import android.content.Context
import ar.inversion.core.Job
import ar.inversion.core.JobEvent
import ar.inversion.core.JobSample
import ar.inversion.core.Level
import ar.inversion.core.Pause
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Guarda cada trabajo como un archivo JSON en la memoria interna del teléfono. */
class JobStore(ctx: Context) {
    private val dir = File(ctx.filesDir, "trabajos").apply { mkdirs() }

    fun save(j: Job) {
        val f = File(dir, "${j.id}.json")
        val tmp = File(dir, "${j.id}.tmp")
        tmp.writeText(toJson(j).toString())
        tmp.renameTo(f)
    }

    fun delete(id: String) { File(dir, "$id.json").delete() }

    fun all(): List<Job> = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        .mapNotNull { runCatching { fromJson(JSONObject(it.readText())) }.getOrNull() }
        .sortedByDescending { it.startMs }

    private fun JSONObject.putN(k: String, v: Any?) = put(k, v ?: JSONObject.NULL)
    private fun JSONObject.dbl(k: String) = if (isNull(k) || !has(k)) null else getDouble(k)
    private fun JSONObject.lng(k: String) = if (isNull(k) || !has(k)) null else getLong(k)
    private fun JSONObject.lvl(k: String) = if (isNull(k) || !has(k)) null else runCatching { Level.valueOf(getString(k)) }.getOrNull()

    private fun toJson(j: Job) = JSONObject().apply {
        put("v", 1); put("id", j.id); put("client", j.client); put("field", j.field)
        putN("plannedHa", j.plannedHa); putN("doneHa", j.doneHa); put("notes", j.notes); put("zone", j.zone)
        put("startMs", j.startMs); putN("endMs", j.endMs); putN("lat", j.lat); putN("lon", j.lon); put("demo", j.demo)
        put("pauses", JSONArray().apply { j.pauses.forEach { p -> put(JSONObject().apply { put("s", p.startMs); putN("e", p.endMs); put("r", p.reason) }) } })
        put("events", JSONArray().apply { j.events.forEach { e -> put(JSONObject().apply { put("t", e.ms); put("x", e.text); putN("l", e.level?.name) }) } })
        put("samples", JSONArray().apply {
            j.samples.forEach { s ->
                put(JSONObject().apply {
                    put("t", s.ms); putN("l", s.level?.name); put("a", s.applying)
                    put("tp", JSONArray().apply { s.temps.forEach { put(it ?: JSONObject.NULL) } })
                    putN("g", s.gradient); putN("w", s.windKmh); putN("dt", s.deltaT); putN("tc", s.tempC); putN("h", s.humidity)
                    putN("la", s.lat); putN("lo", s.lon)
                })
            }
        })
    }

    private fun fromJson(o: JSONObject): Job {
        val pauses = o.optJSONArray("pauses") ?: JSONArray()
        val events = o.optJSONArray("events") ?: JSONArray()
        val samples = o.optJSONArray("samples") ?: JSONArray()
        return Job(
            id = o.getString("id"), client = o.optString("client"), field = o.optString("field"),
            plannedHa = o.dbl("plannedHa"), doneHa = o.dbl("doneHa"), notes = o.optString("notes"),
            zone = o.optString("zone", java.time.ZoneId.systemDefault().id),
            startMs = o.getLong("startMs"), endMs = o.lng("endMs"), lat = o.dbl("lat"), lon = o.dbl("lon"), demo = o.optBoolean("demo"),
            pauses = (0 until pauses.length()).map { pauses.getJSONObject(it).let { p -> Pause(p.getLong("s"), p.lng("e"), p.optString("r")) } },
            events = (0 until events.length()).map { events.getJSONObject(it).let { e -> JobEvent(e.getLong("t"), e.optString("x"), e.lvl("l")) } },
            samples = (0 until samples.length()).map { i ->
                val s = samples.getJSONObject(i)
                val tp = s.optJSONArray("tp") ?: JSONArray()
                JobSample(s.getLong("t"), s.lvl("l"), s.optBoolean("a", true),
                    (0 until tp.length()).map { k -> if (tp.isNull(k)) null else tp.getDouble(k) },
                    s.dbl("g"), s.dbl("w"), s.dbl("dt"), s.dbl("tc"), s.dbl("h"), s.dbl("la"), s.dbl("lo"))
            },
        )
    }
}
