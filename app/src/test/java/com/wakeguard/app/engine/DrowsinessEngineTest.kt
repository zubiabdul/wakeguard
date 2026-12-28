package com.wakeguard.app.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class DrowsinessEngineTest {
    private val open = FaceMetrics(ear = 0.30f, mar = 0.1f, pitch = 0.5f)
    private val closed = FaceMetrics(ear = 0.10f, mar = 0.1f, pitch = 0.5f)
    private val T0 = 9_000L   // first timestamp after an 8 s calibration

    private fun calibrated(m: FaceMetrics = open): DrowsinessEngine {
        val e = DrowsinessEngine()
        var t = 0L
        while (t <= 8_100) { e.onFrame(t, m); t += 100 }
        return e
    }

    @Test fun blinkDoesNotAlert() {
        val e = calibrated(); var t = T0
        repeat(3) { e.onFrame(t, closed); t += 100 }       // 300 ms blink
        assertEquals(AlertLevel.NONE, e.onFrame(t, open).level)
    }

    @Test fun longClosureEscalates() {
        val e = calibrated(); var t = T0; var s = e.onFrame(t, closed)
        while (t < T0 + 3_000) { t += 100; s = e.onFrame(t, closed) }
        assertEquals(AlertLevel.CRITICAL, s.level)
    }

    @Test fun perclosWarningClearsOnceEyesStayOpen() {
        val e = calibrated(); var t = T0; var s = e.onFrame(t, open)
        repeat(21) {
            repeat(7) { t += 100; s = e.onFrame(t, closed) }
            repeat(7) { t += 100; s = e.onFrame(t, open) }
        }
        assertEquals(AlertLevel.WARNING, s.level)
        repeat(30) { t += 100; s = e.onFrame(t, open) }     // 3 s eyes wide open
        assertEquals(AlertLevel.NONE, s.level)
    }

    @Test fun changedPostureIsNotAPermanentNod() {
        val e = calibrated(); var t = T0
        val shifted = open.copy(pitch = 0.8f)
        var s = e.onFrame(t, shifted)
        repeat(55) { t += 100; s = e.onFrame(t, shifted) }
        assertEquals(AlertLevel.NONE, s.level)
    }

    @Test fun blendshapeBlinkCountsAsClosedEvenIfEarLooksOpen() {
        val e = calibrated(); var t = T0
        val dimClosed = FaceMetrics(ear = 0.30f, mar = 0.1f, pitch = 0.5f, blink = 0.9f)
        var s = e.onFrame(t, dimClosed)
        repeat(20) { t += 100; s = e.onFrame(t, dimClosed) }
        assertEquals(AlertLevel.ALARM, s.level)
    }

    @Test fun naturallyNarrowEyesStayNormalAfterWideEyedSpikes() {
        val narrow = FaceMetrics(ear = 0.20f, mar = 0.1f, pitch = 0.5f)
        val wide = narrow.copy(ear = 0.32f)
        val e = calibrated(narrow); var t = T0; var s = e.onFrame(t, narrow)
        repeat(100) { t += 100; s = e.onFrame(t, wide) }    // 10 s of forced wide eyes
        repeat(60) { t += 100; s = e.onFrame(t, narrow) }   // back to natural droopy lids
        assertEquals(AlertLevel.NONE, s.level)
    }

    @Test fun narrowEyesStillDetectRealClosure() {
        val narrow = FaceMetrics(ear = 0.20f, mar = 0.1f, pitch = 0.5f)
        val shut = narrow.copy(ear = 0.05f)
        val e = calibrated(narrow); var t = T0; var s = e.onFrame(t, shut)
        repeat(20) { t += 100; s = e.onFrame(t, shut) }
        assertEquals(AlertLevel.ALARM, s.level)
    }

    @Test fun yawnDetectedFromMouthRatio() {
        val e = calibrated(); var t = T0
        val yawn = open.copy(mar = 0.7f)
        var s = e.onFrame(t, yawn)
        repeat(15) { t += 100; s = e.onFrame(t, yawn) }
        assertEquals(1, s.yawns)
        assertEquals(AlertLevel.WARNING, s.level)
    }

    @Test fun yawnDetectedFromJawOpenWhenLandmarksMissIt() {
        val e = calibrated(); var t = T0
        val yawn = open.copy(mar = 0.1f, jaw = 0.8f)
        var s = e.onFrame(t, yawn)
        repeat(15) { t += 100; s = e.onFrame(t, yawn) }
        assertEquals(1, s.yawns)
    }

    @Test fun briefDipDuringYawnDoesNotCancelIt() {
        val e = calibrated(); var t = T0
        val hi = open.copy(mar = 0.7f)
        var s = e.onFrame(t, hi)
        repeat(5) { t += 100; s = e.onFrame(t, hi) }
        repeat(2) { t += 100; s = e.onFrame(t, open) }
        repeat(6) { t += 100; s = e.onFrame(t, hi) }
        assertEquals(1, s.yawns)
    }
}
