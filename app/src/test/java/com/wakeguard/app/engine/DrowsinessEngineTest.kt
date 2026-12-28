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

    @Test fun perclosWarningClearsOnceEyesStayOpen() {
        val e = calibrated(); var t = 6_000L; var s = e.onFrame(t, open)
        // 30 s of slow blinking: 0.7 s closed / 0.7 s open -> PERCLOS ~50 %
        repeat(21) {
            repeat(7) { t += 100; s = e.onFrame(t, closed) }
            repeat(7) { t += 100; s = e.onFrame(t, open) }
        }
        assertEquals(AlertLevel.WARNING, s.level)
        repeat(30) { t += 100; s = e.onFrame(t, open) }     // 3 s eyes wide open
        assertEquals(AlertLevel.NONE, s.level)
    }

    @Test fun changedPostureIsNotAPermanentNod() {
        val e = calibrated(); var t = 6_000L
        val shifted = open.copy(pitch = 0.8f)
        var s = e.onFrame(t, shifted)
        repeat(55) { t += 100; s = e.onFrame(t, shifted) }  // 5.5 s in the new posture
        assertEquals(AlertLevel.NONE, s.level)
    }

    @Test fun blendshapeBlinkCountsAsClosedEvenIfEarLooksOpen() {
        val e = calibrated(); var t = 6_000L
        val dimClosed = FaceMetrics(ear = 0.30f, mar = 0.1f, pitch = 0.5f, blink = 0.9f)
        var s = e.onFrame(t, dimClosed)
        repeat(20) { t += 100; s = e.onFrame(t, dimClosed) }
        assertEquals(AlertLevel.ALARM, s.level)
    }
}
