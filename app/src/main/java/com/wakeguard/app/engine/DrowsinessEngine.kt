package com.wakeguard.app.engine

import kotlin.math.abs

enum class AlertLevel { NONE, WARNING, ALARM, CRITICAL }

/**
 * Per-frame measurements extracted from face landmarks.
 * [blink] is the model's eye-blink score (0 open .. 1 closed), or -1 when unavailable.
 */
data class FaceMetrics(
    val ear: Float, val mar: Float, val pitch: Float,
    val blink: Float = -1f,
    val jaw: Float = -1f,   // jawOpen blendshape score, -1 if unavailable
)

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
    val luma: Int = 0,
    val closedBelow: Float = 0f,
    val mar: Float = 0f,
    val jaw: Float = -1f,
)

/**
 * Pure-Kotlin drowsiness logic (no Android deps, so it is unit-testable).
 * Feed it one frame at a time via [onFrame]; timestamps are in milliseconds.
 * All thresholds are starting points and need tuning on real drivers.
 */
class DrowsinessEngine(private val cfg: Config = Config()) {

    data class Config(
        val calibrationMs: Long = 8_000,
        val closedRatio: Float = 0.65f,      // eye "closed" when EAR < baseline * ratio
        val blinkClosed: Float = 0.75f,      // ...or when the blink score >= max(this, calibrated blink + margin)
        val blinkMargin: Float = 0.35f,
        val baselineRate: Float = 0.002f,    // very slow drift to follow lighting/posture
        val baselineMinFactor: Float = 0.85f, // baseline may never leave this band around the calibrated value
        val baselineMaxFactor: Float = 1.10f,
        val warnMs: Long = 800,              // closure longer than a blink
        val alarmMs: Long = 1_500,
        val criticalMs: Long = 2_500,        // microsleep
        val perclosWindowMs: Long = 60_000,
        val perclosMinDataMs: Long = 20_000,
        val perclosWarn: Float = 0.20f,
        val perclosClearMs: Long = 2_000,    // PERCLOS warning clears once eyes stay open this long
        val yawnMar: Float = 0.50f,          // mouth aspect ratio from landmarks...
        val yawnJaw: Float = 0.50f,          // ...OR the model's jawOpen score
        val yawnMinMs: Long = 1_000,
        val yawnGapMs: Long = 400,           // brief dips while the mouth is open don't reset a yawn
        val nodDelta: Float = 0.12f,         // |pitch - baselinePitch|
        val nodMs: Long = 1_000,
        val nodMaxMs: Long = 4_000,          // a deviation lasting longer is a new posture, not a nod
        val pitchAdapt: Float = 0.005f,
        val noFaceMs: Long = 3_000,
    )

    private val calibEar = ArrayList<Float>()
    private val calibPitch = ArrayList<Float>()
    private val calibBlink = ArrayList<Float>()
    private var calibBaseEar = 0f
    private var closedBlink = 0.75f
    private var calibStart = -1L
    private var baseEar = 0f
    private var closedThreshold = 0f
    private var basePitch = 0f
    private var calibrated = false

    private val window = ArrayDeque<Pair<Long, Boolean>>()
    private var closedSince = -1L
    private var lastClosedTs = 0L
    private var yawnSince = -1L
    private var lastMouthOpenTs = 0L
    private var yawnCounted = false
    private var nodSince = -1L
    private var noFaceSince = -1L
    private var yawns = 0

    fun reset() {
        calibEar.clear(); calibPitch.clear(); calibBlink.clear(); calibStart = -1L; calibrated = false
        window.clear(); closedSince = -1L; lastClosedTs = 0L; yawnSince = -1L; yawnCounted = false
        nodSince = -1L; noFaceSince = -1L; yawns = 0
    }

    fun onFrame(ts: Long, m: FaceMetrics?): DrowsinessState {
        if (m == null) return onNoFace(ts)
        noFaceSince = -1L

        if (!calibrated) return calibrate(ts, m)

        // --- eye closure: geometry (EAR) OR the model's blink score (more robust in poor light) ---
        val closed = m.ear < closedThreshold || (m.blink >= 0f && m.blink >= closedBlink)
        if (closed) {
            if (closedSince < 0) closedSince = ts
            lastClosedTs = ts
        } else {
            closedSince = -1L
            adaptBaseline(m.ear)
        }
        val closedMs = if (closedSince >= 0) ts - closedSince else 0L
        val openMs = if (closed) 0L else ts - lastClosedTs

        // --- PERCLOS over a rolling window ---
        window.addLast(ts to closed)
        while (window.isNotEmpty() && ts - window.first().first > cfg.perclosWindowMs) window.removeFirst()
        val hasEnoughData = window.size > 1 && ts - window.first().first >= cfg.perclosMinDataMs
        val perclos = if (hasEnoughData) window.count { it.second }.toFloat() / window.size else 0f

        // --- yawn ---
        val mouthOpen = m.mar > cfg.yawnMar || (m.jaw >= 0f && m.jaw > cfg.yawnJaw)
        if (mouthOpen) {
            lastMouthOpenTs = ts
            if (yawnSince < 0) yawnSince = ts
            if (!yawnCounted && ts - yawnSince >= cfg.yawnMinMs) { yawns++; yawnCounted = true }
        } else if (yawnSince >= 0 && ts - lastMouthOpenTs > cfg.yawnGapMs) {
            yawnSince = -1L; yawnCounted = false
        }

        // --- head nod (relative to an adaptive baseline) ---
        val nodding = abs(m.pitch - basePitch) > cfg.nodDelta
        if (nodding) {
            if (nodSince < 0) nodSince = ts
        } else {
            nodSince = -1L
            basePitch += cfg.pitchAdapt * (m.pitch - basePitch)
        }
        var nodMs = if (nodSince >= 0) ts - nodSince else 0L
        if (nodMs > cfg.nodMaxMs) {          // driver simply changed posture: accept it
            basePitch = m.pitch; nodSince = -1L; nodMs = 0L
        }

        // --- decide level (highest wins) ---
        var level = AlertLevel.NONE
        var msg = "Alert"
        fun raise(l: AlertLevel, text: String) { if (l.ordinal > level.ordinal) { level = l; msg = text } }

        if (closedMs >= cfg.criticalMs) raise(AlertLevel.CRITICAL, "Microsleep! Eyes closed")
        else if (closedMs >= cfg.alarmMs) raise(AlertLevel.ALARM, "Eyes closed – wake up")
        else if (closedMs >= cfg.warnMs) raise(AlertLevel.WARNING, "Eyes closing")
        // PERCLOS only alerts while closures are recent: eyes open for 2 s -> back to normal.
        if (perclos >= cfg.perclosWarn && openMs < cfg.perclosClearMs) raise(AlertLevel.WARNING, "Fatigue detected (PERCLOS)")
        if (nodMs >= cfg.nodMs) raise(AlertLevel.WARNING, "Head nodding")
        if (yawnSince >= 0 && ts - yawnSince >= cfg.yawnMinMs) raise(AlertLevel.WARNING, "Yawning")

        return DrowsinessState(
            running = true, faceDetected = true, ear = m.ear, perclos = perclos,
            closedMs = closedMs, yawns = yawns, level = level, message = msg,
            closedBelow = closedThreshold, mar = m.mar, jaw = m.jaw,
        )
    }

    private fun adaptBaseline(ear: Float) {
        // Ignore deliberate wide-eyed spikes: they must NOT raise what counts as "normal".
        if (ear > baseEar * 1.15f) return
        baseEar += cfg.baselineRate * (ear - baseEar)
        baseEar = baseEar.coerceIn(calibBaseEar * cfg.baselineMinFactor, calibBaseEar * cfg.baselineMaxFactor)
        closedThreshold = baseEar * cfg.closedRatio
    }

    private fun calibrate(ts: Long, m: FaceMetrics): DrowsinessState {
        if (calibStart < 0) calibStart = ts
        calibEar += m.ear; calibPitch += m.pitch
        if (m.blink >= 0f) calibBlink += m.blink
        if (ts - calibStart >= cfg.calibrationMs) {
            baseEar = calibEar.sorted()[calibEar.size / 2]       // median resists blinks
            calibBaseEar = baseEar
            val baseBlink = if (calibBlink.size >= 10) calibBlink.sorted()[calibBlink.size / 2] else 0f
            closedBlink = maxOf(cfg.blinkClosed, baseBlink + cfg.blinkMargin).coerceAtMost(0.95f)
            basePitch = calibPitch.sorted()[calibPitch.size / 2]
            closedThreshold = baseEar * cfg.closedRatio
            lastClosedTs = ts
            calibrated = true
        }
        return DrowsinessState(
            running = true, calibrating = true, faceDetected = true, ear = m.ear,
            message = "Calibrating – sit naturally, relaxed eyes, look at the road",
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
