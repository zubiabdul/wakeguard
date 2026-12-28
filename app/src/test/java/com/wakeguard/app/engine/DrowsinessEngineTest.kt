package com.wakeguard.app.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class DrowsinessEngineTest {
    private val open = FaceMetrics(ear = 0.30f, mar = 0.1f, pitch = 0.5f)
    private val closed = FaceMetrics(ear = 0.10f, mar = 0.1f, pitch = 0.5f)

    private fun calibrated(): DrowsinessEngine {
        val e = DrowsinessEngine()
        var t = 0L
        while (t <= 5_100) { e.onFrame(t, open); t += 100 }
        return e
    }

    @Test fun blinkDoesNotAlert() {
        val e = calibrated(); var t = 6_000L
        repeat(3) { e.onFrame(t, closed); t += 100 }       // 300 ms blink
        assertEquals(AlertLevel.NONE, e.onFrame(t, open).level)
    }

    @Test fun longClosureEscalates() {
        val e = calibrated(); var t = 6_000L; var s = e.onFrame(t, closed)
        while (t < 6_000 + 3_000) { t += 100; s = e.onFrame(t, closed) }
        assertEquals(AlertLevel.CRITICAL, s.level)
    }
}
