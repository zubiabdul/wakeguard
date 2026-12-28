package com.wakeguard.app

import android.content.Context
import com.wakeguard.app.engine.DrowsinessEngine

/** Persisted user setting: how easily the app decides your eyes are closed. */
object Settings {
    val LABELS = listOf("Relaxed", "Normal", "Sensitive")
    private const val PREFS = "wakeguard"
    private const val KEY = "sensitivity"

    fun get(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, 1).coerceIn(0, 2)

    fun set(ctx: Context, level: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, level).apply()
    }

    fun engineConfig(ctx: Context): DrowsinessEngine.Config = when (get(ctx)) {
        0 -> DrowsinessEngine.Config(closedRatio = 0.55f, blinkClosed = 0.80f, warnMs = 1_000)
        2 -> DrowsinessEngine.Config(closedRatio = 0.75f, blinkClosed = 0.65f, warnMs = 700)
        else -> DrowsinessEngine.Config()
    }
}
