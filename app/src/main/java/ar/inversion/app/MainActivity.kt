package ar.inversion.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import ar.inversion.core.Level

private val Green = Color(0xFF1F9D55)
private val Amber = Color(0xFFE0A106)
private val Red = Color(0xFFD62D20)
private val Ink = Color(0xFF11201A)
private val Mute = Color(0xFF5B6B63)
private val Panel = Color(0xFFF4F7F5)

private fun Level?.color() = when (this) { Level.STOP -> Red; Level.WARN -> Amber; Level.OK -> Green; null -> Mute }
private fun Level?.label() = when (this) { Level.STOP -> "Frenar"; Level.WARN -> "Precaución"; Level.OK -> "Aplicar"; null -> "Esperando datos" }
private fun f1(v: Double?) = v?.let { "%.1f".format(it) } ?: "--"
private fun f2(v: Double?) = v?.let { "%.2f".format(it) } ?: "--"

class MainActivity : ComponentActivity() {
    private val vm: TowerViewModel by viewModels()

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) ensureBluetoothOn() else vm.scanError = "Sin permisos de Bluetooth y ubicación la app no puede leer los sensores"
    }
    private val enableBt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.startBluetooth() }

    private fun neededPerms(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun ensureBluetoothOn() {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter != null && !adapter.isEnabled) {
            try { enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } catch (_: SecurityException) { vm.startBluetooth() }
        } else vm.startBluetooth()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { MaterialTheme { Screen(vm) } }
    }

    override fun onStart() {
        super.onStart()
        val missing = neededPerms().filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) ensureBluetoothOn() else perms.launch(missing.toTypedArray())
    }
}

@Composable
fun Screen(vm: TowerViewModel) {
    var pickHeight by remember { mutableStateOf<Int?>(null) }
    var pickKestrel by remember { mutableStateOf(false) }
    val v = vm.verdict

    Column(Modifier.fillMaxSize().background(Color.White).verticalScroll(rememberScrollState())) {
        // Semáforo
        Column(Modifier.fillMaxWidth().background(v?.level.color()).statusBarsPadding().padding(20.dp)) {
            Text(v?.level.label(), color = if (v?.level == Level.WARN) Ink else Color.White, fontSize = 44.sp, fontWeight = FontWeight.Bold)
            Text(v?.reasons?.joinToString(". ") ?: "Buscando sensores…", color = if (v?.level == Level.WARN) Ink else Color.White, fontSize = 16.sp)
            if (vm.alarmActive) {
                Spacer(Modifier.height(10.dp))
                Button(onClick = { vm.silence() }, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Red)) { Text("Silenciar alarma") }
            }
        }
        vm.scanError?.let { Text(it, color = Red, modifier = Modifier.padding(16.dp)) }

        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Section("Perfil del mástil") {
                Profile(vm.temps, vm.heights, v?.level)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                    Text("Arriba menos abajo", color = Mute)
                    val g = v?.gradient
                    Text(if (g == null) "sin dato" else "%+.2f °C".format(g), fontSize = 32.sp, fontWeight = FontWeight.Bold, color = v?.level.color())
                }
                Spark(vm.history, vm.thresholds.gStop)
                Text("Últimos 10 minutos. La franja roja es zona de inversión.", color = Mute, fontSize = 13.sp)
            }

            Section("Kestrel 5500") {
                Text(vm.kestrelStatus, color = Mute)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Figure("Viento, km/h", f1(vm.kestrel.windKmh), Modifier.weight(1f))
                    Figure("Delta T, °C", f1(vm.kestrel.deltaT), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Figure("Temperatura, °C", f1(vm.kestrel.tempC), Modifier.weight(1f))
                    Figure("Humedad, %", vm.kestrel.humidity?.let { "%.0f".format(it) } ?: "--", Modifier.weight(1f))
                }
                OutlinedButton(onClick = { pickKestrel = true }) { Text(if (vm.kestrelMac == null) "Elegir Kestrel" else "Cambiar Kestrel") }
            }

            Section("Sensores de la torre") {
                val now = System.currentTimeMillis()
                vm.heights.forEachIndexed { i, h ->
                    val mac = vm.assigned.getOrNull(i)
                    val s = mac?.let { vm.sensors[it] }
                    val age = s?.let { (now - it.lastSeenMs) / 1000 }
                    val lost = s == null || age!! > vm.thresholds.sensorTimeoutSec
                    Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(10.dp)).clickable { pickHeight = i }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("%.1f m".format(h), fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.width(72.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (mac == null) "Tocá para asignar" else s?.name ?: mac, fontWeight = FontWeight.Medium)
                            Text(when {
                                mac == null -> "Sin sensor"
                                s == null -> "Sin señal"
                                else -> "hace ${age}s · pila ${s.battery ?: "--"}% · ${s.rssi} dBm · corr. " + "%+.2f".format(vm.offsets[i])
                            }, color = if (lost && mac != null) Red else Mute, fontSize = 13.sp)
                        }
                        Text(f2(vm.temps.getOrNull(i)), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (vm.calibrating) {
                    LinearProgressIndicator(progress = { vm.calProgress }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { vm.cancelCalibration() }) { Text("Cancelar calibración") }
                } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.startCalibration() }) { Text("Calibrar los 3 juntos") }
                    TextButton(onClick = { vm.resetCalibration() }) { Text("Borrar") }
                }
                vm.calMessage?.let { Text(it, color = Mute, fontSize = 13.sp) }
            }

            Settings(vm)

            Section("Registro") {
                if (vm.log.isEmpty()) Text("Sin cambios todavía", color = Mute)
                vm.log.forEach { e ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(10.dp).background(e.level.color(), RoundedCornerShape(5.dp)))
                        Text(e.time, fontWeight = FontWeight.Bold)
                        Text(e.text, fontSize = 14.sp)
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding())
        }
    }

    pickHeight?.let { idx ->
        val now = System.currentTimeMillis()
        val list = vm.sensors.values.filter { now - it.lastSeenMs < 60_000 }.sortedByDescending { it.rssi }
        AlertDialog(onDismissRequest = { pickHeight = null },
            title = { Text("Sensor a %.1f m".format(vm.heights[idx])) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (list.isEmpty()) Text("No se ven sensores BTHome. Revisá que tengan el firmware pvvx con formato BTHome y que la ubicación del teléfono esté activada.")
                    Text("Consejo: calentá un sensor con la mano y fijate cuál sube.", color = Mute, fontSize = 13.sp)
                    list.forEach { s ->
                        Text("${s.name ?: s.mac} · ${f2(s.tempC)} °C · ${s.rssi} dBm",
                            Modifier.fillMaxWidth().clickable { vm.assign(idx, s.mac); pickHeight = null }.padding(vertical = 10.dp))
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
                Column {
                    if (list.isEmpty()) Text("No se ve ninguna Kestrel. Prendela, cerrá la app LiNK y esperá unos segundos.")
                    list.forEach { k ->
                        Text("${k.name ?: k.mac} · ${k.rssi} dBm",
                            Modifier.fillMaxWidth().clickable { vm.chooseKestrel(k.mac); pickKestrel = false }.padding(vertical = 10.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickKestrel = false }) { Text("Cerrar") } })
    }
}

@Composable
private fun Settings(vm: TowerViewModel) {
    var open by remember { mutableStateOf(false) }
    Section("Ajustes") {
        TextButton(onClick = { open = !open }) { Text(if (open) "Ocultar ajustes" else "Mostrar ajustes") }
        if (!open) return@Section
        var pin by remember { mutableStateOf(vm.prefs.kestrelPin) }
        OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(4) }, label = { Text("PIN de la Kestrel (4 dígitos)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.setKestrelPin(pin) }, enabled = pin.length == 4) { Text("Guardar PIN") }
            OutlinedButton(onClick = { vm.releaseKestrel() }) { Text("Liberar Kestrel") }
        }
        Text("Al conectarse con PIN, la Kestrel queda vinculada a este teléfono. Para volver a usar la app LiNK, tocá Liberar Kestrel.", color = Mute, fontSize = 13.sp)

        val t = vm.thresholds
        Num("Inversión desde (°C)", t.gStop) { vm.updateThresholds(t.copy(gStop = it)) }
        Num("Sostenida durante (min)", t.persistSec / 60.0) { vm.updateThresholds(t.copy(persistSec = (it * 60).toInt())) }
        Num("Viento calmo bajo (km/h)", t.wCalm) { vm.updateThresholds(t.copy(wCalm = it)) }
        Num("Frenar con viento desde (km/h)", t.wMax) { vm.updateThresholds(t.copy(wMax = it)) }
        Num("Frenar con Delta T mayor a", t.dtMax) { vm.updateThresholds(t.copy(dtMax = it)) }
        Num("Salida del sol (hora)", t.sunriseMin / 60.0) { vm.updateThresholds(t.copy(sunriseMin = (it * 60).toInt())) }
        Num("Puesta del sol (hora)", t.sunsetMin / 60.0) { vm.updateThresholds(t.copy(sunsetMin = (it * 60).toInt())) }
        Text("Las horas van en decimal: 20,17 es 20:10.", color = Mute, fontSize = 13.sp)
    }
}

@Composable
private fun Num(label: String, value: Double, onSet: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf("%.2f".format(value).trimEnd('0').trimEnd(',', '.')) }
    OutlinedTextField(text, { s ->
        text = s
        s.replace(',', '.').toDoubleOrNull()?.let(onSet)
    }, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink)
        content()
    }
}

@Composable
private fun Figure(label: String, value: String, modifier: Modifier) {
    Column(modifier.background(Color.White, RoundedCornerShape(10.dp)).padding(12.dp)) {
        Text(value, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Mute, fontSize = 14.sp)
    }
}

/** Perfil vertical: temperatura en el eje horizontal y altura en el vertical. */
@Composable
private fun Profile(temps: List<Double?>, heights: List<Double>, level: Level?) {
    val color = level.color()
    Box(Modifier.fillMaxWidth().height(300.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val left = 40.dp.toPx(); val right = size.width - 30.dp.toPx()
            val top = 20.dp.toPx(); val bottom = size.height - 24.dp.toPx()
            val maxH = (heights.maxOrNull() ?: 5.0) * 1.1
            val pts = temps.mapIndexedNotNull { i, t -> t?.let { i to it } }
            val mid = if (pts.isEmpty()) 0.0 else pts.map { it.second }.average()
            val span = maxOf(1.0, pts.maxOfOrNull { kotlin.math.abs(it.second - mid) } ?: 0.0) * 1.4
            fun x(t: Double) = (left + (t - (mid - span)) / (2 * span) * (right - left)).toFloat()
            fun y(h: Double) = (bottom - h / maxH * (bottom - top)).toFloat()
            drawLine(Ink, Offset(0f, bottom), Offset(size.width, bottom), 4f)
            drawRect(Mute, Offset(left - 28.dp.toPx(), y(maxH)), androidx.compose.ui.geometry.Size(6.dp.toPx(), bottom - y(maxH)))
            if (pts.size >= 2) {
                val path = Path()
                pts.forEachIndexed { k, (i, t) -> if (k == 0) path.moveTo(x(t), y(heights[i])) else path.lineTo(x(t), y(heights[i])) }
                drawPath(path, color, style = Stroke(width = 5.dp.toPx()))
            }
            heights.forEachIndexed { i, h ->
                val t = temps.getOrNull(i)
                if (t == null) drawCircle(Red, 7.dp.toPx(), Offset(left - 25.dp.toPx(), y(h)))
                else drawCircle(color, 9.dp.toPx(), Offset(x(t), y(h)))
            }
        }
        // Etiquetas de cada punto
        Column(Modifier.align(Alignment.TopEnd).padding(top = 4.dp), horizontalAlignment = Alignment.End) {
            heights.indices.reversed().forEach { i ->
                Text("%.1f m: %s".format(heights[i], temps.getOrNull(i)?.let { "%.2f °C".format(it) } ?: "sin datos"),
                    fontSize = 13.sp, color = if (temps.getOrNull(i) == null) Red else Ink)
            }
        }
    }
}

@Composable
private fun Spark(hist: List<Double?>, gStop: Double) {
    Canvas(Modifier.fillMaxWidth().height(90.dp)) {
        val vals = hist.filterNotNull()
        val lo = minOf(-1.5, vals.minOrNull() ?: 0.0); val hi = maxOf(1.5, vals.maxOrNull() ?: 0.0)
        fun y(v: Double) = (size.height - (v - lo) / (hi - lo) * size.height).toFloat()
        drawRect(Red.copy(alpha = 0.12f), Offset(0f, 0f), androidx.compose.ui.geometry.Size(size.width, y(gStop)))
        drawLine(Mute.copy(alpha = 0.4f), Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 2f)
        val path = Path(); var started = false
        hist.forEachIndexed { i, v ->
            val x = i / 299f * size.width
            if (v == null) { started = false; return@forEachIndexed }
            if (!started) { path.moveTo(x, y(v)); started = true } else path.lineTo(x, y(v))
        }
        drawPath(path, Ink, style = Stroke(width = 2.dp.toPx()))
    }
}
