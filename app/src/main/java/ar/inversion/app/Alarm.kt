package ar.inversion.app

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Sonido y vibración de alarma; usa el canal de alarma para sonar aunque el teléfono esté en silencio de multimedia. */
class Alarm(ctx: Context) {
    private val tone = try { ToneGenerator(AudioManager.STREAM_ALARM, 100) } catch (_: Exception) { null }
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)

    fun ring() {
        tone?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 2500)
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 250, 500, 250, 800), -1))
    }

    fun warnBeep() { tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 300) }

    fun release() { tone?.release() }
}
