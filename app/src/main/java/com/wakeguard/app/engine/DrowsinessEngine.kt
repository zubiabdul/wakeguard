package com.wakeguard.app.engine

import kotlin.math.abs

enum class AlertLevel { NONE, WARNING, ALARM, CRITICAL }

/** Per-frame measurements extracted from face landmarks. */
data class FaceMetrics(val ear: Float, val mar: Float, val pitch: Float)

/** Snapshot published to the UI and the alarm player. */
data class DrowsinessState(
    val running: Boolean = false,
    val calibrating: Boolean = false,
    val faceDetected: Boolean = false,
    val ear: Float = 0f,
    val perclos: Float = 0f,
    val closedMs: Long = 0,
    val yawns: Int = 0,
    val level: AlertLevel = AlertLevel.NONE,
    val message: String = "Not running",
)

/**
 * Pure-Kotlin drowsiness logic (no Android deps, so it is unit-testable).
 * Feed it one frame at a time via [onFrame]; timestamps are in milliseconds.
 * All thresholds are starting points and need tuning on real drivers.
 */
class DrowsinessEngine(private val cfg: Config = Config()) {

    data class Config(
        val calibrationMs: Long = 5_000,
        val closedRatio: Float = 0.70f,      // eye "closed" when EAR < baseline * ratio
        val warnMs: Long = 800,              // closure longer than a blink
        val alarmMs: Long = 1_500,
        val criticalMs: Long = 2_500,        // microsleep
        val perclosWindowMs: Long = 60_000,
        val perclosWarn: Float = 0.15f,
        val yawnMar: Float = 0.60f,
        val yawnMinMs: Long = 1_200,
        val nodDelta: Float = 0.12f,         // |pitch - baselinePitch|
        val nodMs: Long = 1_000,
        val noFaceMs: Long = 3_000,
    )

    private val calibEar = ArrayList<Float>()
    private val calibPitch = ArrayList<Float>()
    private var calibStart = -1L
    private var closedThreshold = 0f
    private var basePitch = 0f
    private var calibrated = false

    private val window = ArrayDeque<Pair<Long, Boolean>>()
    private var closedSince = -1L
    private var yawnSince = -1L
    private var yawnCounted = false
    private var nodSince = -1L
    private var noFaceSince = -1L
    private var yawns = 0

    fun reset() {
        calibEar.clear(); calibPitch.clear(); calibStart = -1L; calibrated = false
        window.clear(); closedSince = -1L; yawnSince = -1L; yawnCounted = false
        nodSince = -1L; noFaceSince = -1L; yawns = 0
    }

    fun onFrame(ts: Long, m: FaceMetrics?): DrowsinessState {
        if (m == null) return onNoFace(ts)
        noFaceSince = -1L

        if (!calibrated) return calibrate(ts, m)

        // --- eye closure duration (blinks are < ~400 ms, so they never reach warnMs) ---
        val closed = m.ear < closedThreshold
        if (closed) { if (closedSince < 0) closedSince = ts } else closedSince = -1L
        val closedMs = if (closedSince >= 0) ts - closedSince else 0L

        // --- PERCLOS over a rolling window ---
        window.addLast(ts to closed)
        while (window.isNotEmpty() && ts - window.first().first > cfg.perclosWindowMs) window.removeFirst()
        val hasEnoughData = window.size > 1 && ts - window.first().first >= 10_000
        val perclos = if (hasEnoughData) window.count { it.second }.toFloat() / window.size else 0f

        // --- yawn ---
        if (m.mar > cfg.yawnMar) {
            if (yawnSince < 0) yawnSince = ts
            if (!yawnCounted && ts - yawnSince >= cfg.yawnMinMs) { yawns++; yawnCounted = true }
        } else { yawnSince = -1L; yawnCounted = false }

        // --- head nod ---
        val nodding = abs(m.pitch - basePitch) > cfg.nodDelta
        if (nodding) { if (nodSince < 0) nodSince = ts } else nodSince = -1L
        val nodMs = if (nodSince >= 0) ts - nodSince else 0L

        // --- decide level (highest wins) ---
        var level = AlertLevel.NONE
        var msg = "Alert"
        fun raise(l: AlertLevel, text: String) { if (l.ordinal > level.ordinal) { level = l; msg = text } }

        if (closedMs >= cfg.criticalMs) raise(AlertLevel.CRITICAL, "Microsleep! Eyes closed")
        else if (closedMs >= cfg.alarmMs) raise(AlertLevel.ALARM, "Eyes closed – wake up")
        else if (closedMs >= cfg.warnMs) raise(AlertLevel.WARNING, "Eyes closing")
        if (perclos >= cfg.perclosWarn) raise(AlertLevel.WARNING, "Fatigue detected (PERCLOS)")
        if (nodMs >= cfg.nodMs) raise(AlertLevel.WARNING, "Head nodding")
        if (yawnSince >= 0 && ts - yawnSince >= cfg.yawnMinMs) raise(AlertLevel.WARNING, "Yawning")

        return DrowsinessState(
            running = true, faceDetected = true, ear = m.ear, perclos = perclos,
            closedMs = closedMs, yawns = yawns, level = level, message = msg,
        )
    }

    private fun calibrate(ts: Long, m: FaceMetrics): DrowsinessState {
        if (calibStart < 0) calibStart = ts
        calibEar += m.ear; calibPitch += m.pitch
        if (ts - calibStart >= cfg.calibrationMs) {
            val baseEar = calibEar.sorted()[calibEar.size / 2]   // median resists blinks
            basePitch = calibPitch.sorted()[calibPitch.size / 2]
            closedThreshold = baseEar * cfg.closedRatio
            calibrated = true
        }
        return DrowsinessState(
            running = true, calibrating = true, faceDetected = true, ear = m.ear,
            message = "Calibrating – look at the road with eyes open",
        )
    }

    private fun onNoFace(ts: Long): DrowsinessState {
        if (noFaceSince < 0) noFaceSince = ts
        closedSince = -1L
        val lost = ts - noFaceSince
        val warn = calibrated && lost >= cfg.noFaceMs
        return DrowsinessState(
            running = true, calibrating = !calibrated, faceDetected = false,
            level = if (warn) AlertLevel.WARNING else AlertLevel.NONE,
            message = if (warn) "Face not visible – check phone position" else "Looking for face…",
        )
    }
}
