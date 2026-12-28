package ar.inversion.app

import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Bitácora de la conexión Bluetooth para ver en qué paso falla. No guarda PIN ni mediciones. */
class Diagnostics {
    private val main = Handler(Looper.getMainLooper())
    private val fmt = DateTimeFormatter.ofPattern("HH:mm:ss")
    val lines = mutableStateListOf<String>()

    fun add(text: String) {
        val line = LocalTime.now().format(fmt) + "  " + text
        main.post { lines.add(line); while (lines.size > 120) lines.removeAt(0) }
    }

    fun report(state: List<String>): String =
        (listOf("Inversión térmica: diagnóstico de la Kestrel",
            "Teléfono: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}") + state + "" + lines).joinToString("\n")
}
