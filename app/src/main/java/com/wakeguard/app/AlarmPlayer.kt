package com.wakeguard.app

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import com.wakeguard.app.engine.AlertLevel

/**
 * Escalating buzzer: slow single beeps -> faster beeps -> near-continuous loud tone.
 * Uses STREAM_ALARM so it is audible over music/navigation. Always call from any thread;
 * work is marshalled to the main looper.
 */
class AlarmPlayer(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    @Suppress("DEPRECATION")
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    private var tone: ToneGenerator? = null
    private var current = AlertLevel.NONE

    private val ticker = object : Runnable {
        override fun run() {
            when (current) {
                AlertLevel.NONE -> return
                AlertLevel.WARNING -> { beep(ToneGenerator.TONE_PROP_BEEP, 200, 60); vibrate(120) }
                AlertLevel.ALARM -> { beep(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 400, 85); vibrate(300) }
                AlertLevel.CRITICAL -> { beep(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 600, 100); vibrate(500) }
            }
            main.postDelayed(this, intervalFor(current))
        }
    }

    fun setLevel(level: AlertLevel) {
        main.post {
            if (level == current) return@post
            current = level
            main.removeCallbacks(ticker)
            if (level != AlertLevel.NONE) main.post(ticker)
        }
    }

    fun release() {
        main.post {
            current = AlertLevel.NONE
            main.removeCallbacks(ticker)
            tone?.release(); tone = null
        }
    }

    private fun intervalFor(l: AlertLevel) = when (l) {
        AlertLevel.WARNING -> 1500L
        AlertLevel.ALARM -> 700L
        AlertLevel.CRITICAL -> 450L
        AlertLevel.NONE -> 1000L
    }

    private fun beep(type: Int, ms: Int, volume: Int) {
        tone?.release()
        tone = ToneGenerator(AudioManager.STREAM_ALARM, volume).also { it.startTone(type, ms) }
    }

    private fun vibrate(ms: Long) {
        vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
