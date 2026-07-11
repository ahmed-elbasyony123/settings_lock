package app.morphe.settingslock

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

object HapticManager {

    private fun vibrator(context: Context): Vibrator {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(VibratorManager::class.java)
            manager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }

    // VibrationEffect (the whole class, not just createWaveform) requires
    // API 26. Every call in this file goes through oneShot() or pattern(),
    // so guarding here covers success/error/lockout/unlock uniformly.
    private fun oneShot(context: Context, durationMs: Long) {
        val vibrator = vibrator(context)
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(durationMs)
        }
    }

    private fun pattern(context: Context, timings: LongArray) {
        val vibrator = vibrator(context)
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(timings, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(timings, -1)
        }
    }

    fun success(context: Context) = oneShot(context, 30)

    // Two short pulses — deliberately distinct from success/unlock's single pulse.
    fun error(context: Context) = pattern(context, longArrayOf(0, 50, 60, 50))

    fun lockout(context: Context) = oneShot(context, 150)

    fun unlock(context: Context) = oneShot(context, 40)
}
