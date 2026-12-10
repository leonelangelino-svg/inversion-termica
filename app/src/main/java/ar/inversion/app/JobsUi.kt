package ar.inversion.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ar.inversion.core.Job
import ar.inversion.core.JobCsv
import ar.inversion.core.JobSummary
import ar.inversion.core.Level
import kotlinx.coroutines.delay

private fun hm(ms: Long): String { val m = ms / 60000; return "%d:%02d".format(m / 60, m % 60) }
private fun haText(v: Double?) = v?.let { "%.2f".format(it).trimEnd('0').trimEnd(',', '.') + " ha" } ?: "-- ha"
private fun parseHa(s: String) = s.replace(',', '.').toDoubleOrNull()

@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    return now
}

/** Pastilla para el semáforo: muestra el trabajo en curso desde cualquier pantalla. */
@Composable
fun JobPill(vm: TowerViewModel, fg: Color, onClick: () -> Unit) {
    val j = vm.job ?: return
    val now = rememberNow()
    Column(Modifier.border(2.dp, fg, RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (j.paused) "EN PAUSA" else "TRABAJANDO", color = fg, fontSize = 13.sp, fontWeight = FontWeight.Black)
        Text("${j.field.ifBlank { j.client }} · ${hm(j.workMs(now))}", color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun JobsTab(vm: TowerViewModel) {
    val j = vm.job
    if (j == null) NewJobPanel(vm) else CurrentJobPanel(vm, j)
    HistoryPanel(vm)
}

@Composable
private fun NewJobPanel(vm: TowerViewModel) {
    val pal = LocalPal.current
    var client by remember { mutableStateOf("") }
    var field by remember { mutableStateOf("") }
    var ha by remember { mutableStateOf("") }
    Panel("Nuevo trabajo") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(client, { client = it }, label = { Text("Cliente / productor") }, singleLine = true, modifier = Modifier.weight(1.3f))
            OutlinedTextField(field, { field = it }, label = { Text("Lote") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(ha, { ha = it.filter { c -> c.isDigit() || c == ',' || c == '.' } }, label = { Text("Hectáreas del lote") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(0.8f))
        }
        val recent = vm.jobs.map { it.client }.filter { it.isNotBlank() }.distinct().take(6)
        if (recent.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Recientes:", color = pal.mute, fontSize = 13.sp)
            recent.forEach { c -> AssistChip(onClick = { client = c }, label = { Text(c, fontSize = 13.sp, maxLines = 1) }) }
        }
        Button(onClick = { vm.startJob(client, field, parseHa(ha)); client = ""; field = ""; ha = "" },
            enabled = client.isNotBlank() && field.isNotBlank(), modifier = Modifier.fillMaxWidth().height(60.dp),
            colors = ButtonDefaults.buttonColors(containerColor = pal.ok, contentColor = Color.White)) {
            Text("INICIAR TRABAJO", fontSize = 20.sp, fontWeight = FontWeight.Black)
        }
        Text("Desde que tocás Iniciar, la app guarda el clima cada minuto y cada cambio del semáforo, con la hora y la posición del teléfono, hasta que tocás Fin.",
            color = pal.mute, fontSize = 13.sp)
        if (vm.demo != null) Text("Ojo: el modo demo está prendido; el trabajo quedará marcado con datos simulados.", color = pal.stop, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CurrentJobPanel(vm: TowerViewModel, j: Job) {
    val pal = LocalPal.current
    val now = rememberNow()
    var askPause by remember { mutableStateOf(false) }
    var askFinish by remember { mutableStateOf(false) }
    Panel("Trabajo en curso") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) {
                Text("${j.client} · ${j.field}", color = pal.ink, fontSize = 22.sp, fontWeight = FontWeight.Black, maxLines = 1)
                Text("Inicio ${JobCsv.local(j.startMs, j.zone).substring(11, 16)}" + (j.plannedHa?.let { " · lote ${haText(it)}" } ?: "") +
                    " · ${j.samples.size} registros de clima" + if (j.lat != null) " · con GPS" else " · sin GPS todavía",
                    color = pal.mute, fontSize = 14.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Aplicando", color = pal.mute, fontSize = 13.sp)
                Text(hm(j.workMs(now)), color = pal.ink, fontSize = 30.sp, fontWeight = FontWeight.Black)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("En pausa", color = pal.mute, fontSize = 13.sp)
                Text(hm(j.pausedMs(now)), color = pal.mute, fontSize = 30.sp, fontWeight = FontWeight.Black)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (j.paused) Button(onClick = { vm.resumeJob() }, modifier = Modifier.weight(1f).height(60.dp),
                colors = ButtonDefaults.buttonColors(containerColor = pal.ok, contentColor = Color.White)) {
                Text("REANUDAR", fontSize = 20.sp, fontWeight = FontWeight.Black)
            } else Button(onClick = { askPause = true }, modifier = Modifier.weight(1f).height(60.dp),
                colors = ButtonDefaults.buttonColors(containerColor = pal.warn, contentColor = Color(0xFF1A1300))) {
                Text("PAUSA", fontSize = 20.sp, fontWeight = FontWeight.Black)
            }
            Button(onClick = { askFinish = true }, modifier = Modifier.weight(1f).height(60.dp),
                colors = ButtonDefaults.buttonColors(containerColor = pal.stop, contentColor = Color.White)) {
                Text("FIN DEL TRABAJO", fontSize = 20.sp, fontWeight = FontWeight.Black)
            }
        }
        if (j.paused) j.pauses.last().let { p ->
            Text("En pausa desde las ${JobCsv.local(p.startMs, j.zone).substring(11, 16)}: ${p.reason}", color = pal.ink, fontWeight = FontWeight.SemiBold)
        }
    }
    if (askPause) {
        val reasons = listOf("Recarga / baterías", "Clima: inversión", "Clima: viento", "Clima: Delta T", "Desperfecto", "Otro")
        AlertDialog(onDismissRequest = { askPause = false }, title = { Text("¿Por qué pausás?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    reasons.forEach { r ->
                        Text(r, fontSize = 18.sp, modifier = Modifier.fillMaxWidth().clickable { vm.pauseJob(r); askPause = false }.padding(vertical = 10.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { askPause = false }) { Text("Cancelar") } })
    }
    if (askFinish) {
        var ha by remember { mutableStateOf(j.plannedHa?.let { "%.2f".format(it).trimEnd('0').trimEnd(',', '.') } ?: "") }
        var notes by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { askFinish = false }, title = { Text("Fin del trabajo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(ha, { ha = it.filter { c -> c.isDigit() || c == ',' || c == '.' } }, label = { Text("Hectáreas realizadas") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notas (producto, dosis, observaciones)") })
                }
            },
            confirmButton = { Button(onClick = { vm.finishJob(parseHa(ha), notes); askFinish = false }) { Text("Terminar") } },
            dismissButton = { TextButton(onClick = { askFinish = false }) { Text("Seguir trabajando") } })
    }
}

@Composable
private fun HistoryPanel(vm: TowerViewModel) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf<Job?>(null) }
    var deleting by remember { mutableStateOf<Job?>(null) }
    val done = vm.jobs.filter { it.finished }
    Panel("Trabajos hechos") {
        if (done.isEmpty()) Text("Todavía no hay trabajos terminados.", color = pal.mute)
        done.forEach { j ->
            val s = JobSummary.of(j)
            val worst = when { s.minutesStop > 0 -> Level.STOP; s.minutesWarn > 0 -> Level.WARN; s.samples > 0 -> Level.OK; else -> null }
            Row(Modifier.fillMaxWidth().background(pal.bg, RoundedCornerShape(10.dp)).border(1.dp, pal.line, RoundedCornerShape(10.dp))
                .clickable { editing = j }.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(14.dp).background(when (worst) { Level.STOP -> pal.stop; Level.WARN -> pal.warn; Level.OK -> pal.ok; null -> pal.mute }, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text("${j.client} · ${j.field} · ${haText(j.doneHa)}", color = pal.ink, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(JobCsv.local(j.startMs, j.zone).substring(0, 16) + " · ${hm(j.workMs(j.endMs!!))} aplicando · viento " +
                        (s.windMin?.let { "%.0f-%.0f km/h".format(it, s.windMax) } ?: "--") + (if (j.demo) " · DEMO" else ""),
                        color = pal.mute, fontSize = 13.sp, maxLines = 1)
                }
                OutlinedButton(onClick = { runCatching { JobExport.share(ctx, listOf(JobExport.pdf(ctx, j)), j) } }) { Text("Informe") }
                OutlinedButton(onClick = { runCatching { JobExport.share(ctx, listOf(JobExport.csv(ctx, j, vm.heights)), j) } }) { Text("Planilla") }
            }
        }
        if (done.isNotEmpty()) Text("Informe: PDF para el productor. Planilla: CSV minuto a minuto (se abre en Excel) para cruzar con los vuelos del T50. Tocá un trabajo para corregirlo.",
            color = pal.mute, fontSize = 13.sp)
    }
    editing?.let { j ->
        var client by remember(j.id) { mutableStateOf(j.client) }
        var field by remember(j.id) { mutableStateOf(j.field) }
        var ha by remember(j.id) { mutableStateOf(j.doneHa?.let { "%.2f".format(it).trimEnd('0').trimEnd(',', '.') } ?: "") }
        var notes by remember(j.id) { mutableStateOf(j.notes) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("Corregir trabajo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(client, { client = it }, label = { Text("Cliente") }, singleLine = true)
                    OutlinedTextField(field, { field = it }, label = { Text("Lote") }, singleLine = true)
                    OutlinedTextField(ha, { ha = it.filter { c -> c.isDigit() || c == ',' || c == '.' } }, label = { Text("Hectáreas realizadas") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notas") })
                }
            },
            confirmButton = { Button(onClick = { vm.updateJob(j.copy(client = client.trim(), field = field.trim(), doneHa = parseHa(ha), notes = notes.trim())); editing = null }) { Text("Guardar") } },
            dismissButton = { TextButton(onClick = { deleting = j; editing = null }) { Text("Borrar", color = pal.stop) } })
    }
    deleting?.let { j ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("¿Borrar este trabajo?") },
            text = { Text("${j.client} · ${j.field}. Se borra del teléfono y no se puede recuperar.") },
            confirmButton = { Button(onClick = { vm.deleteJob(j.id); deleting = null }, colors = ButtonDefaults.buttonColors(containerColor = pal.stop)) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } })
    }
}
