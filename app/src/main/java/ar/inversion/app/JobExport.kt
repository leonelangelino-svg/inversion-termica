package ar.inversion.app

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import ar.inversion.core.Job
import ar.inversion.core.JobCsv
import ar.inversion.core.JobSummary
import ar.inversion.core.Level
import java.io.File
import java.util.Locale

/** Arma la planilla CSV y el informe PDF de un trabajo y los comparte (WhatsApp, mail, Drive…). */
object JobExport {
    private val es = Locale("es", "AR")
    private fun n(v: Double?, d: Int = 1) = v?.let { String.format(es, "%.${d}f", it) } ?: "--"

    private fun baseName(j: Job): String {
        val clean = { s: String -> s.trim().replace(Regex("[^A-Za-z0-9áéíóúñÁÉÍÓÚÑ_-]+"), "_").take(30) }
        return "trabajo_" + JobCsv.local(j.startMs, j.zone).take(10) + "_" + clean(j.client) + "_" + clean(j.field)
    }

    private fun outDir(ctx: Context) = File(ctx.cacheDir, "export").apply { mkdirs() }

    fun csv(ctx: Context, j: Job, heights: List<Double>): File {
        val f = File(outDir(ctx), baseName(j) + ".csv")
        // BOM para que Excel reconozca los acentos.
        f.writeText("﻿" + JobCsv.write(j, heights), Charsets.UTF_8)
        return f
    }

    fun pdf(ctx: Context, j: Job): File {
        val doc = PdfDocument()
        val w = 595; val h = 842; val m = 40f
        val title = Paint().apply { textSize = 18f; typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true }
        val bold = Paint().apply { textSize = 11f; typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true }
        val body = Paint().apply { textSize = 11f; isAntiAlias = true }
        val small = Paint().apply { textSize = 9f; color = Color.DKGRAY; isAntiAlias = true }
        var page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create())
        var c = page.canvas
        var y = m + 10
        var pageNo = 1
        fun newPageIfNeeded(need: Float) {
            if (y + need < h - m) return
            doc.finishPage(page); pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pageNo).create()); c = page.canvas; y = m + 10
        }
        fun line(label: String, value: String) {
            newPageIfNeeded(16f); c.drawText(label, m, y, bold); c.drawText(value, m + 190, y, body); y += 16
        }
        fun heading(s: String) { newPageIfNeeded(30f); y += 8; c.drawText(s, m, y, title.apply { textSize = 13f }); y += 18 }

        val now = System.currentTimeMillis()
        val s = JobSummary.of(j)
        BitmapFactory.decodeResource(ctx.resources, R.drawable.logo)?.let { logo ->
            val lw = 110f; val lh = lw * logo.height / logo.width
            c.drawBitmap(logo, null, RectF(w - m - lw, m - 16, w - m, m - 16 + lh), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        c.drawText("Registro de aplicación con dron", m, y, title.apply { textSize = 18f }); y += 26
        line("Cliente", j.client.ifBlank { "--" })
        line("Lote", j.field.ifBlank { "--" })
        line("Hectáreas realizadas", n(j.doneHa, 2) + if (j.plannedHa != null) "  (previstas ${n(j.plannedHa, 2)})" else "")
        line("Inicio", JobCsv.local(j.startMs, j.zone))
        line("Fin", j.endMs?.let { JobCsv.local(it, j.zone) } ?: "en curso")
        line("Tiempo aplicando", "${JobCsv.minutes(j.workMs(now))} min (pausas: ${JobCsv.minutes(j.pausedMs(now))} min)")
        if (j.lat != null && j.lon != null) line("Ubicación (GPS)", "${n(j.lat, 5)}, ${n(j.lon, 5)}")
        if (j.notes.isNotBlank()) line("Notas", j.notes.take(70))
        if (j.demo) { y += 4; c.drawText("ATENCIÓN: incluye datos simulados del modo demo.", m, y, bold.apply { color = Color.RED }); bold.color = Color.BLACK; y += 16 }

        heading("Condiciones durante la aplicación")
        line("Viento (km/h)", "mín ${n(s.windMin)} · prom ${n(s.windAvg)} · máx ${n(s.windMax)}")
        line("Delta T", "mín ${n(s.dtMin)} · máx ${n(s.dtMax)}")
        line("Temperatura (°C)", "mín ${n(s.tempMin)} · máx ${n(s.tempMax)}")
        line("Humedad (%)", "mín ${n(s.humMin, 0)} · máx ${n(s.humMax, 0)}")
        line("Inversión máx. (arriba−abajo)", n(s.gradMax, 2) + " °C")
        line("Semáforo (minutos)", "verde ${s.minutesOk} · amarillo ${s.minutesWarn} · rojo ${s.minutesStop}")

        // Gráfico simple del viento y del semáforo a lo largo del trabajo.
        val pts = j.samples
        if (pts.size >= 2) {
            heading("Viento y semáforo en el tiempo")
            newPageIfNeeded(130f)
            val gx = m; val gw = w - 2 * m; val gy = y; val gh = 90f
            val t0 = pts.first().ms; val t1 = pts.last().ms.coerceAtLeast(t0 + 1)
            val wMax = maxOf(20.0, pts.mapNotNull { it.windKmh }.maxOrNull() ?: 0.0)
            fun px(t: Long) = gx + (t - t0).toFloat() / (t1 - t0) * gw
            val band = Paint()
            pts.zipWithNext().forEach { (a, b) ->
                band.color = when { !a.applying -> Color.LTGRAY; a.level == Level.STOP -> Color.rgb(209, 34, 26); a.level == Level.WARN -> Color.rgb(229, 160, 0); a.level == Level.OK -> Color.rgb(21, 128, 61); else -> Color.LTGRAY }
                c.drawRect(px(a.ms), gy + gh + 4, px(b.ms), gy + gh + 14, band)
            }
            val axis = Paint().apply { color = Color.GRAY; strokeWidth = 0.8f }
            c.drawLine(gx, gy + gh, gx + gw, gy + gh, axis); c.drawLine(gx, gy, gx, gy + gh, axis)
            val pen = Paint().apply { color = Color.rgb(20, 70, 160); strokeWidth = 1.6f; isAntiAlias = true }
            pts.zipWithNext().forEach { (a, b) ->
                val wa = a.windKmh; val wb = b.windKmh
                if (wa != null && wb != null) c.drawLine(px(a.ms), gy + gh - (wa / wMax * gh).toFloat(), px(b.ms), gy + gh - (wb / wMax * gh).toFloat(), pen)
            }
            c.drawText("${n(wMax, 0)} km/h", gx + 3, gy + 9, small)
            c.drawText(JobCsv.local(t0, j.zone).substring(11, 16), gx, gy + gh + 26, small)
            val endTxt = JobCsv.local(t1, j.zone).substring(11, 16)
            c.drawText(endTxt, gx + gw - small.measureText(endTxt), gy + gh + 26, small)
            c.drawText("Línea azul: viento. Franja: verde aplicar, amarillo precaución, rojo frenar, gris pausa.", gx + 60, gy + gh + 26, small)
            y = gy + gh + 44
        }

        if (j.pauses.isNotEmpty()) {
            heading("Pausas")
            j.pauses.forEach { p ->
                line(JobCsv.local(p.startMs, j.zone).substring(11, 16) + " a " + (p.endMs?.let { JobCsv.local(it, j.zone).substring(11, 16) } ?: "--"),
                    "${JobCsv.minutes((p.endMs ?: j.endMs ?: now) - p.startMs)} min · ${p.reason.ifBlank { "sin motivo" }}")
            }
        }
        if (j.events.isNotEmpty()) {
            heading("Cambios del semáforo y eventos")
            j.events.forEach { e ->
                newPageIfNeeded(14f)
                c.drawText(JobCsv.local(e.ms, j.zone).substring(11, 16), m, y, bold)
                c.drawText((JobCsv.levelName(e.level).let { if (it.isEmpty()) "" else "$it · " } + e.text).take(90), m + 50, y, body); y += 14
            }
        }
        newPageIfNeeded(30f); y += 14
        c.drawText("Mediciones: torre con 3 sensores de temperatura y estación Kestrel 5500. Horas locales (${j.zone}).", m, y, small); y += 12
        c.drawText("El detalle minuto a minuto está en la planilla CSV del mismo trabajo.", m, y, small)
        doc.finishPage(page)
        val f = File(outDir(ctx), baseName(j) + ".pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    fun share(ctx: Context, files: List<File>, j: Job) {
        val uris = ArrayList(files.map { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) })
        val i = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = if (files.all { it.extension == "pdf" }) "application/pdf" else "*/*"
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "Trabajo ${j.client} - ${j.field}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, "Enviar trabajo").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
