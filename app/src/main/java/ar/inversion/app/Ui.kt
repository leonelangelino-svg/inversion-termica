package ar.inversion.app

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ar.inversion.core.Level
import ar.inversion.core.Recommended
import ar.inversion.core.Thresholds
import ar.inversion.core.WindDirection
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// ---------- Colores ----------
data class Pal(val bg: Color, val panel: Color, val ink: Color, val mute: Color, val line: Color,
               val ok: Color, val warn: Color, val stop: Color, val accent: Color)

val DayPalette = Pal(Color.White, Color(0xFFF1F4F2), Color(0xFF0E1A15), Color(0xFF4F5E57), Color(0xFFD5DDD9),
    Color(0xFF15803D), Color(0xFFE5A000), Color(0xFFD1221A), Color(0xFF15803D))
val NightPalette = Pal(Color(0xFF0B0F0D), Color(0xFF161D1A), Color(0xFFEAF1EC), Color(0xFFA3B3AA), Color(0xFF2A3530),
    Color(0xFF2FBF67), Color(0xFFF2B417), Color(0xFFF0473D), Color(0xFF2FBF67))
val LocalPal = staticCompositionLocalOf { DayPalette }

private fun Pal.of(l: Level?) = when (l) { Level.STOP -> stop; Level.WARN -> warn; Level.OK -> ok; null -> mute }
private fun onLevel(l: Level?) = if (l == Level.WARN) Color(0xFF1A1300) else Color.White
private fun Level?.label() = when (this) { Level.STOP -> "FRENAR"; Level.WARN -> "PRECAUCIÓN"; Level.OK -> "APLICAR"; null -> "ESPERANDO" }
/** Teléfonos con poca altura en horizontal: hay que achicar para que nada quede cortado. */
@Composable
private fun shortScreen() = LocalConfiguration.current.screenHeightDp < 390

private fun f1(v: Double?) = v?.let { "%.1f".format(it) } ?: "--"
/** Límite sin decimales de más: 5, 7,5. */
private fun lim(v: Double) = if (v % 1.0 == 0.0) "%.0f".format(v) else "%.1f".format(v)
private fun range(r: ClosedFloatingPointRange<Double>, unit: String) = "${lim(r.start)} a ${lim(r.endInclusive)} $unit"
private fun f2(v: Double?) = v?.let { "%.2f".format(it) } ?: "--"

private fun gradLevel(g: Double?, t: Thresholds) = when { g == null -> null; g >= t.gStop -> Level.STOP; g >= t.gNear -> Level.WARN; else -> Level.OK }
private fun windLevel(w: Double?, t: Thresholds) = when { w == null -> null; w < t.wCalm || w > t.wMax -> Level.STOP; w < t.wLow || w > t.wHigh -> Level.WARN; else -> Level.OK }
private fun dtLevel(d: Double?, t: Thresholds) = when { d == null -> null; d > t.dtMax -> Level.STOP; d > t.dtHigh || d < t.dtLow -> Level.WARN; else -> Level.OK }

// ---------- Estructura: menú lateral (la pantalla va horizontal sobre el control del dron) ----------
private enum class Tab(val label: String, val icon: ImageVector) {
    TORRE("Torre", Icons.Filled.Home), TRABAJO("Trabajo", Icons.Filled.DateRange), EQUIPOS("Equipos", Icons.Filled.List),
    AJUSTES("Ajustes", Icons.Filled.Settings), REGISTRO("Registro", Icons.Filled.Info)
}

@Composable
fun AppScreen(vm: TowerViewModel) {
    val pal = LocalPal.current
    var tab by rememberSaveable { mutableStateOf(Tab.TORRE) }
    Row(Modifier.fillMaxSize().background(pal.bg).systemBarsPadding()) {
        NavigationRail(containerColor = pal.panel, modifier = Modifier.fillMaxHeight()) {
            Spacer(Modifier.weight(1f))
            Tab.entries.forEach { t ->
                NavigationRailItem(selected = tab == t, onClick = { tab = t },
                    icon = { Icon(t.icon, contentDescription = null) },
                    label = { Text(t.label, fontSize = 13.sp) },
                    colors = NavigationRailItemDefaults.colors(selectedIconColor = pal.ink, selectedTextColor = pal.ink,
                        unselectedIconColor = pal.mute, unselectedTextColor = pal.mute, indicatorColor = pal.line))
            }
            Spacer(Modifier.weight(1f))
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            StatusBanner(vm, compact = tab != Tab.TORRE) { tab = Tab.TRABAJO }
            vm.scanError?.let { Text(it, color = pal.stop, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
            if (tab == Tab.TORRE) TowerTab(vm, Modifier.weight(1f))
            else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (tab) {
                    Tab.TRABAJO -> JobsTab(vm)
                    Tab.EQUIPOS -> DevicesTab(vm)
                    Tab.AJUSTES -> SettingsTab(vm)
                    else -> LogTab(vm)
                }
            }
        }
    }
}

// ---------- Semáforo (franja de arriba) ----------
@Composable
private fun StatusBanner(vm: TowerViewModel, compact: Boolean, openJob: () -> Unit) {
    val pal = LocalPal.current
    val v = vm.verdict
    val low = shortScreen()
    val bg = pal.of(v?.level); val fg = onLevel(v?.level)
    Row(Modifier.fillMaxWidth().background(bg).padding(horizontal = 16.dp, vertical = if (compact || low) 6.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        LevelIcon(v?.level, fg, if (compact) 34.dp else if (low) 48.dp else 64.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(v?.level.label(), color = fg, fontSize = if (compact) 22.sp else if (low) 30.sp else 40.sp, fontWeight = FontWeight.Black, lineHeight = if (compact) 24.sp else if (low) 32.sp else 42.sp)
                if (vm.demo != null) Text("DEMO", color = bg, fontSize = 13.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.background(fg, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                Spacer(Modifier.weight(1f))
                Logo(Modifier.height(if (compact) 24.dp else if (low) 32.dp else 42.dp))
            }
            Text(v?.reasons?.joinToString(" · ") ?: "Buscando sensores…", color = fg, fontSize = if (compact) 13.sp else if (low) 15.sp else 17.sp,
                fontWeight = FontWeight.SemiBold, maxLines = if (compact) 1 else 2, lineHeight = if (low) 18.sp else 20.sp, overflow = TextOverflow.Ellipsis)
        }
        JobPill(vm, fg, openJob)
        if (vm.alarmActive) Button(onClick = { vm.silence() }, modifier = Modifier.height(if (compact) 40.dp else 56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = pal.stop)) {
            Text("SILENCIAR", fontSize = 17.sp, fontWeight = FontWeight.Black)
        }
    }
}

/** Logo de la empresa sobre fondo blanco: el dron es azul oscuro y se perdería sobre el semáforo o de noche. */
@Composable
private fun Logo(modifier: Modifier) {
    Image(painterResource(R.drawable.logo), contentDescription = "INGEDRONES METEO",
        modifier = modifier.aspectRatio(520f / 214f).background(Color.White, RoundedCornerShape(6.dp)).padding(3.dp))
}

/** Ícono dibujado: tilde (aplicar), triángulo con ! (precaución), octógono con barra (frenar). */
@Composable
private fun LevelIcon(level: Level?, color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension; val c = Offset(s / 2, s / 2); val w = s * 0.11f
        when (level) {
            Level.OK -> {
                drawCircle(color, s / 2 - w / 2, c, style = Stroke(w))
                val p = Path().apply { moveTo(s * .28f, s * .52f); lineTo(s * .44f, s * .67f); lineTo(s * .73f, s * .36f) }
                drawPath(p, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            Level.WARN -> {
                val p = Path().apply { moveTo(s / 2, s * .06f); lineTo(s * .96f, s * .9f); lineTo(s * .04f, s * .9f); close() }
                drawPath(p, color, style = Stroke(w * .9f, join = StrokeJoin.Round))
                drawLine(color, Offset(s / 2, s * .36f), Offset(s / 2, s * .62f), w, StrokeCap.Round)
                drawCircle(color, w * .6f, Offset(s / 2, s * .77f))
            }
            Level.STOP -> {
                val p = Path(); for (i in 0 until 8) {
                    val a = Math.PI / 8 + i * Math.PI / 4
                    val pt = Offset(c.x + (s / 2) * cos(a).toFloat(), c.y + (s / 2) * sin(a).toFloat())
                    if (i == 0) p.moveTo(pt.x, pt.y) else p.lineTo(pt.x, pt.y)
                }; p.close()
                drawPath(p, color)
                drawLine(Color(0xFFD1221A), Offset(s * .25f, c.y), Offset(s * .75f, c.y), w * 1.3f, StrokeCap.Round)
            }
            null -> drawCircle(color, s / 2 - w / 2, c, style = Stroke(w))
        }
    }
}

// ---------- Pantalla Torre: semáforo arriba, Kestrel al medio, perfil abajo ----------
@Composable
private fun TowerTab(vm: TowerViewModel, modifier: Modifier) {
    val pal = LocalPal.current
    val t = vm.thresholds
    val g = vm.verdict?.gradient
    val k = vm.kestrel
    val low = shortScreen()
    Column(modifier.fillMaxWidth().padding(if (low) 8.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Kestrel
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Kpi("Viento", f1(k.windKmh), "km/h", windLevel(k.windKmh, t), Modifier.weight(1.8f), range(Recommended.WIND_KMH, "km/h")) {
                WindArrow(WindDirection.usable(k.directionDeg, k.windKmh), noWind = k.directionDeg != null && k.windKmh != null)
            }
            Kpi("Delta T", f1(k.deltaT), "°C", dtLevel(k.deltaT, t), Modifier.weight(1f), range(Recommended.DELTA_T, "°C"))
            Kpi("Temperatura", f1(k.tempC), "°C", null, Modifier.weight(1f),
                "hasta ${lim(Recommended.TEMP_MAX_C)} °C", k.tempC?.let { it > Recommended.TEMP_MAX_C } == true)
            Kpi("Humedad", k.humidity?.let { "%.0f".format(it) } ?: "--", "%", null, Modifier.weight(1f),
                "desde ${lim(Recommended.HUMIDITY_MIN_PCT)} %", k.humidity?.let { it < Recommended.HUMIDITY_MIN_PCT } == true)
        }
        // Perfil
        Row(Modifier.weight(1f).fillMaxWidth().background(pal.panel, RoundedCornerShape(12.dp)).padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.width(150.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("Arriba − abajo", color = pal.mute, fontSize = 14.sp, lineHeight = 17.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
                    Text(g?.let { "%+.2f".format(it) } ?: "--", color = pal.of(gradLevel(g, t)), fontSize = if (low) 28.sp else 36.sp, lineHeight = if (low) 30.sp else 40.sp, fontWeight = FontWeight.Black)
                    Text(when { g == null -> "falta un sensor"; g > 0 -> "inversión: aire atrapado"; else -> "normal: el aire mezcla" },
                        color = pal.ink, fontSize = if (low) 13.sp else 14.sp, lineHeight = 17.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
                }
                DeviceDots(vm, low)
            }
            Profile(vm.temps, vm.heights, gradLevel(g, t), Modifier.weight(1f).fillMaxHeight())
            Spark(vm.history, t.gStop, Modifier.width(150.dp).fillMaxHeight())
        }
    }
}

/** Estado de los equipos: un punto por sensor y uno por la Kestrel. */
@Composable
private fun DeviceDots(vm: TowerViewModel, low: Boolean) {
    val pal = LocalPal.current
    val now = System.currentTimeMillis()
    val timeout = vm.thresholds.sensorTimeoutSec * 1000L
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        // Con poca altura va un resumen: el detalle por sensor ya está en el perfil de al lado.
        if (low) { val n = vm.temps.count { it != null }; Dot("Torre $n de 3", n == 3, "") }
        else vm.heights.forEachIndexed { i, h ->
            val s = vm.assigned.getOrNull(i)?.let { vm.sensors[it] }
            Dot("%.1f m".format(h), vm.temps.getOrNull(i) != null, s?.battery?.let { "pila $it%" } ?: "")
        }
        val kOk = vm.kestrel.lastMs > 0 && now - vm.kestrel.lastMs <= timeout
        Dot("Kestrel", kOk, "")
    }
}

@Composable
private fun Dot(label: String, ok: Boolean, sub: String) {
    val pal = LocalPal.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(12.dp).background(if (ok) pal.ok else pal.stop, CircleShape))
        Text(label, color = pal.ink, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1, fontWeight = FontWeight.Bold)
        if (sub.isNotEmpty()) Text(sub, color = pal.mute, fontSize = 12.sp)
    }
}

@Composable
private fun Kpi(label: String, value: String, unit: String, level: Level?, modifier: Modifier,
                range: String? = null, outOfRange: Boolean = false, side: (@Composable () -> Unit)? = null) {
    val pal = LocalPal.current
    val c = pal.of(level)
    val low = shortScreen()
    Row(modifier.background(pal.panel, RoundedCornerShape(12.dp))
        .border(if (level == null) 1.dp else 3.dp, if (level == null) pal.line else c, RoundedCornerShape(12.dp))
        .padding(horizontal = 12.dp, vertical = if (low) 4.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = pal.mute, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, color = if (level == null) pal.ink else c, fontSize = if (low) 28.sp else 32.sp, lineHeight = if (low) 31.sp else 38.sp, fontWeight = FontWeight.Black, maxLines = 1)
                Text(" $unit", color = pal.mute, fontSize = 14.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 6.dp))
            }
            // Rango recomendado, más chico que el dato. En negrita si la medición quedó afuera.
            if (range != null) Text(range, color = if (outOfRange) pal.ink else pal.mute, fontSize = 13.sp, lineHeight = 16.sp,
                fontWeight = if (outOfRange) FontWeight.Black else FontWeight.Medium, maxLines = 1, softWrap = false)
        }
        side?.invoke()
    }
}

/** Rosa con el norte arriba: la flecha va hacia donde sopla el viento (la deriva); el texto dice de dónde viene. */
@Composable
private fun WindArrow(fromDeg: Int?, noWind: Boolean) {
    val pal = LocalPal.current
    val tm = rememberTextMeasurer()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(46.dp)) {
            val c = center; val r = size.minDimension / 2 - 1.dp.toPx()
            drawCircle(pal.mute, r, c, style = Stroke(1.5.dp.toPx()))
            val n = tm.measure("N", TextStyle(color = pal.mute, fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold))
            drawText(n, topLeft = Offset(c.x - n.size.width / 2, 1.dp.toPx()))
            if (fromDeg != null) rotate(WindDirection.downwind(fromDeg).toFloat(), c) {
                val p = Path().apply {
                    moveTo(c.x, c.y - r * .78f); lineTo(c.x + r * .46f, c.y + r * .6f)
                    lineTo(c.x, c.y + r * .3f); lineTo(c.x - r * .46f, c.y + r * .6f); close()
                }
                drawPath(p, pal.ink)
            }
        }
        Text(if (fromDeg != null) "del ${WindDirection.point(fromDeg)} $fromDeg°" else if (noWind) "calmo" else "--",
            color = pal.ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxWidth().background(pal.panel, RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = pal.ink)
        content()
    }
}

/** Mástil con sus alturas a la izquierda y la temperatura de cada sensor junto a su punto. */
@Composable
private fun Profile(temps: List<Double?>, heights: List<Double>, level: Level?, modifier: Modifier) {
    val pal = LocalPal.current
    val line = pal.of(level)
    val tm = rememberTextMeasurer()
    val label = TextStyle(color = pal.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    val small = TextStyle(color = pal.mute, fontSize = 13.sp)
    Canvas(modifier) {
        val mastX = 56.dp.toPx(); val left = 90.dp.toPx(); val right = size.width - 16.dp.toPx()
        val top = 14.dp.toPx()
        val maxH = (heights.maxOrNull() ?: 5.0) * 1.12
        val pts = temps.mapIndexedNotNull { i, t -> t?.let { i to it } }
        // Sin datos no hay escala de temperatura abajo: ese lugar se aprovecha.
        val bottom = size.height - (if (pts.isEmpty()) 6.dp else 24.dp).toPx()
        val mid = if (pts.isEmpty()) 0.0 else pts.map { it.second }.average()
        val span = maxOf(0.8, pts.maxOfOrNull { abs(it.second - mid) } ?: 0.0) * 1.6
        fun x(t: Double) = (left + (t - (mid - span)) / (2 * span) * (right - left)).toFloat()
        fun y(h: Double) = (bottom - h / maxH * (bottom - top)).toFloat()
        // Altura en pantalla de cada sensor, con separación mínima para que las etiquetas no se pisen ni las tape el suelo.
        val gap = minOf(20.dp.toPx(), (bottom - top) / (heights.size + 0.5f))
        val ys = FloatArray(heights.size)
        heights.indices.sortedBy { heights[it] }.fold(bottom + gap * 0.4f) { below, i ->
            minOf(y(heights[i]), below - gap).also { ys[i] = it }
        }

        // suelo y poste
        drawLine(pal.ink, Offset(0f, bottom), Offset(size.width, bottom), 3.dp.toPx())
        drawRect(pal.mute, Offset(mastX - 3.dp.toPx(), y(maxH)), Size(6.dp.toPx(), bottom - y(maxH)))
        // escala de temperatura
        if (pts.isNotEmpty()) listOf(mid - span * .75, mid, mid + span * .75).forEach { tv ->
            drawLine(pal.line, Offset(x(tv), top), Offset(x(tv), bottom), 1.dp.toPx())
            val r = tm.measure("%.1f°".format(tv), small)
            drawText(r, topLeft = Offset(x(tv) - r.size.width / 2, bottom + 4.dp.toPx()))
        }
        // línea del perfil
        if (pts.size >= 2) {
            val p = Path()
            pts.forEachIndexed { k, (i, t) -> if (k == 0) p.moveTo(x(t), ys[i]) else p.lineTo(x(t), ys[i]) }
            drawPath(p, line, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        heights.forEachIndexed { i, h ->
            val yy = ys[i]
            val hr = tm.measure("%.1f m".format(h), label)
            drawText(hr, topLeft = Offset(mastX - 10.dp.toPx() - hr.size.width, yy - hr.size.height / 2))
            drawRoundRect(pal.ink, Offset(mastX - 9.dp.toPx(), yy - 7.dp.toPx()), Size(18.dp.toPx(), 14.dp.toPx()),
                androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
            val t = temps.getOrNull(i)
            if (t == null) {
                val r = tm.measure("sin datos", label.copy(color = pal.stop))
                drawText(r, topLeft = Offset(left, yy - r.size.height / 2))
            } else {
                val cx = x(t)
                dashed(pal.mute, Offset(mastX + 9.dp.toPx(), yy), Offset(cx, yy))
                drawCircle(pal.panel, 12.dp.toPx(), Offset(cx, yy))
                drawCircle(line, 9.dp.toPx(), Offset(cx, yy))
                val r = tm.measure("%.2f °C".format(t), label)
                val onRight = cx + 16.dp.toPx() + r.size.width < size.width
                drawText(r, topLeft = Offset(if (onRight) cx + 16.dp.toPx() else cx - 16.dp.toPx() - r.size.width, yy - r.size.height - 4.dp.toPx()))
            }
        }
    }
}

private fun DrawScope.dashed(c: Color, a: Offset, b: Offset) {
    val step = 10.dp.toPx(); var x = minOf(a.x, b.x); val end = maxOf(a.x, b.x)
    while (x < end) { drawLine(c, Offset(x, a.y), Offset(minOf(x + 4.dp.toPx(), end), a.y), 1.5.dp.toPx()); x += step }
}

@Composable
private fun Spark(hist: List<Double?>, gStop: Double, modifier: Modifier) {
    val pal = LocalPal.current
    val tm = rememberTextMeasurer()
    Canvas(modifier) {
        val vals = hist.filterNotNull()
        val lo = minOf(-1.5, vals.minOrNull() ?: 0.0); val hi = maxOf(1.5, vals.maxOrNull() ?: 0.0)
        fun y(v: Double) = (size.height - (v - lo) / (hi - lo) * size.height).toFloat()
        drawRect(pal.stop.copy(alpha = 0.15f), Offset.Zero, Size(size.width, y(gStop)))
        drawLine(pal.line, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 2f)
        drawText(tm.measure("inversión", TextStyle(color = pal.stop, fontSize = 13.sp, fontWeight = FontWeight.Bold)), topLeft = Offset(6f, 4f))
        val p = Path(); var started = false
        hist.forEachIndexed { i, v ->
            val xx = i / 299f * size.width
            if (v == null) { started = false; return@forEachIndexed }
            if (!started) { p.moveTo(xx, y(v)); started = true } else p.lineTo(xx, y(v))
        }
        drawPath(p, pal.ink, style = Stroke(2.5.dp.toPx()))
    }
}

// ---------- Pestaña Equipos ----------
@Composable
private fun DevicesTab(vm: TowerViewModel) {
    val pal = LocalPal.current
    var pickHeight by remember { mutableStateOf<Int?>(null) }
    var pickKestrel by remember { mutableStateOf(false) }

    Panel("Sensores de la torre") {
        val now = System.currentTimeMillis()
        Text("Tocá una altura para asignarle un sensor.", color = pal.mute, fontSize = 14.sp)
        vm.heights.forEachIndexed { i, h ->
            val mac = vm.assigned.getOrNull(i)
            val s = mac?.let { vm.sensors[it] }
            val age = s?.let { (now - it.lastSeenMs) / 1000 }
            val lost = s == null || age!! > vm.thresholds.sensorTimeoutSec
            Row(Modifier.fillMaxWidth().background(pal.bg, RoundedCornerShape(10.dp))
                .border(2.dp, if (mac != null && lost) pal.stop else pal.line, RoundedCornerShape(10.dp))
                .clickable { pickHeight = i }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("%.1f m".format(h), color = pal.ink, fontWeight = FontWeight.Black, fontSize = 22.sp, modifier = Modifier.width(80.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (mac == null) "Sin sensor" else s?.name ?: mac, color = pal.ink, fontWeight = FontWeight.SemiBold)
                    Text(when {
                        mac == null -> "Tocá para asignar"
                        s == null -> "Sin señal"
                        else -> "hace ${age}s · pila ${s.battery ?: "--"}% · ${s.rssi} dBm · corr. " + "%+.2f".format(vm.offsets[i])
                    }, color = if (lost && mac != null) pal.stop else pal.mute, fontSize = 13.sp)
                }
                Text(f2(vm.temps.getOrNull(i)), color = pal.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (vm.calibrating) {
            LinearProgressIndicator(progress = { vm.calProgress }, modifier = Modifier.fillMaxWidth().height(8.dp))
            OutlinedButton(onClick = { vm.cancelCalibration() }) { Text("Cancelar calibración") }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.startCalibration() }) { Text("Calibrar los 3 juntos") }
            TextButton(onClick = { vm.resetCalibration() }) { Text("Borrar correcciones") }
        }
        vm.calMessage?.let { Text(it, color = pal.mute, fontSize = 14.sp) }
    }

    Panel("Kestrel 5500") {
        Text(vm.kestrelStatus, color = pal.ink, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Kpi("Temperatura", f1(vm.kestrel.tempC), "°C", null, Modifier.weight(1f))
            Kpi("Humedad", vm.kestrel.humidity?.let { "%.0f".format(it) } ?: "--", "%", null, Modifier.weight(1f))
        }
        OutlinedButton(onClick = { pickKestrel = true }) { Text(if (vm.kestrelMac == null) "Elegir Kestrel" else "Cambiar Kestrel") }
        if (vm.kestrelMac == null) Text("Tocá Elegir Kestrel: la primera vez hay que seleccionarla de la lista.", color = pal.mute, fontSize = 14.sp)
        else OutlinedButton(onClick = { vm.reconnectKestrel() }) { Text("Reconectar") }
    }

    Panel("Diagnóstico de conexión") {
        val ctx = LocalContext.current
        Text("Si la Kestrel no conecta, tocá Enviar diagnóstico. No incluye el PIN.", color = pal.mute, fontSize = 14.sp)
        OutlinedButton(onClick = {
            val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, vm.diagnosticReport())
            ctx.startActivity(Intent.createChooser(i, "Enviar diagnóstico"))
        }) { Text("Enviar diagnóstico") }
        vm.diag.lines.takeLast(12).forEach { Text(it, color = pal.ink, fontSize = 13.sp) }
    }

    pickHeight?.let { idx ->
        val now = System.currentTimeMillis()
        val list = vm.sensors.values.filter { now - it.lastSeenMs < 60_000 }.sortedByDescending { it.rssi }
        AlertDialog(onDismissRequest = { pickHeight = null },
            title = { Text("Sensor a %.1f m".format(vm.heights[idx])) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (list.isEmpty()) Text("No se ve ningún sensor. Revisá que tengan pilas y estén cerca, y esperá unos segundos.")
                    Text("Consejo: calentá un sensor con la mano y fijate cuál sube.", fontSize = 13.sp)
                    list.forEach { s ->
                        Text("${s.name ?: s.mac} · ${f2(s.tempC)} °C · ${s.rssi} dBm",
                            Modifier.fillMaxWidth().clickable { vm.assign(idx, s.mac); pickHeight = null }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickHeight = null }) { Text("Cerrar") } },
            dismissButton = { TextButton(onClick = { vm.assign(idx, null); pickHeight = null }) { Text("Quitar") } })
    }
    if (pickKestrel) {
        val list = vm.kestrels.values.sortedByDescending { it.rssi }
        AlertDialog(onDismissRequest = { pickKestrel = false },
            title = { Text("Elegir Kestrel") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (list.isEmpty()) Text("No se ve ninguna Kestrel. En la Kestrel, poné Bluetooth en ON y la conexión en PC/Mobile; cerrá la app Kestrel LiNK y esperá unos segundos.")
                    list.forEach { k ->
                        Text("${k.name ?: k.mac} · ${k.rssi} dBm",
                            Modifier.fillMaxWidth().clickable { vm.chooseKestrel(k.mac); pickKestrel = false }.padding(vertical = 12.dp))
                    }
                    val others = vm.others.values.sortedByDescending { it.rssi }.take(8)
                    if (list.isEmpty() && others.isNotEmpty()) {
                        Text("Otros equipos cercanos. Si reconocés la Kestrel por el nombre, tocala:", fontSize = 13.sp)
                        others.forEach { k ->
                            Text("${k.name} · ${k.rssi} dBm",
                                Modifier.fillMaxWidth().clickable { vm.chooseKestrel(k.mac); pickKestrel = false }.padding(vertical = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickKestrel = false }) { Text("Cerrar") } })
    }
}

// ---------- Pestaña Ajustes ----------
@Composable
private fun SettingsTab(vm: TowerViewModel) {
    val pal = LocalPal.current
    Panel("Modo demo") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Apagado" to null, "Favorable" to 0, "Precaución" to 1, "Alerta" to 2).forEach { (l, d) ->
                FilterChip(selected = vm.demo == d, onClick = { vm.selectDemo(d) }, label = { Text(l, fontSize = 15.sp) })
            }
        }
        Text("Muestra datos simulados para practicar o enseñar la app. Con el modo demo prendido no se usan los sensores reales.", color = pal.mute, fontSize = 13.sp)
    }
    Panel("Alturas del mástil (m)") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Abajo", "Medio", "Arriba").forEachIndexed { i, l ->
                Box(Modifier.weight(1f)) {
                    Num(l, vm.heights[i]) { v -> vm.saveHeights(vm.heights.toMutableList().also { it[i] = v }) }
                }
            }
        }
    }
    Panel("Pantalla") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Automático", "Día", "Noche").forEachIndexed { i, l ->
                FilterChip(selected = vm.themeMode == i, onClick = { vm.setTheme(i) }, label = { Text(l, fontSize = 15.sp) })
            }
        }
        Text("Noche usa fondo oscuro: más cómodo al amanecer y al atardecer.", color = pal.mute, fontSize = 13.sp)
    }
    Panel("Kestrel") {
        var pin by remember { mutableStateOf(vm.prefs.kestrelPin) }
        OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(4) }, label = { Text("PIN de la Kestrel (4 dígitos)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.setKestrelPin(pin) }, enabled = pin.length == 4) { Text("Guardar PIN") }
            OutlinedButton(onClick = { vm.releaseKestrel() }) { Text("Liberar Kestrel") }
        }
        Text("Al conectarse con PIN, la Kestrel queda vinculada a este teléfono. Para volver a usar la app LiNK, tocá Liberar Kestrel.", color = pal.mute, fontSize = 13.sp)
    }
    Panel("Umbrales de alerta") {
        val t = vm.thresholds
        Num("Inversión desde (°C)", t.gStop) { vm.updateThresholds(t.copy(gStop = it)) }
        Num("Sostenida durante (min)", t.persistSec / 60.0) { vm.updateThresholds(t.copy(persistSec = (it * 60).toInt())) }
        Num("Frenar con viento menor a (km/h)", t.wCalm) { vm.updateThresholds(t.copy(wCalm = it)) }
        Num("Frenar con viento mayor a (km/h)", t.wMax) { vm.updateThresholds(t.copy(wMax = it)) }
        Num("Frenar con Delta T mayor a", t.dtMax) { vm.updateThresholds(t.copy(dtMax = it)) }
        Num("Salida del sol (hora)", t.sunriseMin / 60.0) { vm.updateThresholds(t.copy(sunriseMin = (it * 60).toInt())) }
        Num("Puesta del sol (hora)", t.sunsetMin / 60.0) { vm.updateThresholds(t.copy(sunsetMin = (it * 60).toInt())) }
        Text("Las horas van en decimal: 20,17 es 20:10. Son valores de partida, a ajustar a campo.", color = pal.mute, fontSize = 13.sp)
    }
    Panel("INGEDRONES METEO") {
        Logo(Modifier.height(80.dp))
        Text("Versión ${BuildConfig.VERSION_NAME}", color = pal.mute, fontSize = 14.sp)
    }
    Panel("Recordatorio para el piloto") {
        Text("Verificá ráfagas, dirección del viento, zonas sensibles y la normativa local. Un semáforo verde no autoriza por sí solo una aplicación.",
            color = pal.ink, fontSize = 15.sp)
    }
}

@Composable
private fun Num(label: String, value: Double, onSet: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf("%.2f".format(value).trimEnd('0').trimEnd(',', '.')) }
    OutlinedTextField(text, { s -> text = s; s.replace(',', '.').toDoubleOrNull()?.let(onSet) },
        label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth())
}

// ---------- Pestaña Registro ----------
@Composable
private fun LogTab(vm: TowerViewModel) {
    val pal = LocalPal.current
    Panel("Cambios de estado") {
        if (vm.log.isEmpty()) Text("Sin cambios todavía", color = pal.mute)
        vm.log.forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(14.dp).background(pal.of(e.level), CircleShape))
                Text(e.time, color = pal.ink, fontWeight = FontWeight.Bold)
                Text(e.text, color = pal.ink, fontSize = 15.sp)
            }
        }
    }
}
