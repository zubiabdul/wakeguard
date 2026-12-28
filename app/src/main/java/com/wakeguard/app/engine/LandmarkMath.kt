package com.wakeguard.app.engine

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import kotlin.math.hypot

/** Converts MediaPipe's 478 face landmarks into [FaceMetrics]. */
object LandmarkMath {
    // EAR point order: outer corner, upper1, upper2, inner corner, lower2, lower1
    private val LEFT_EYE = intArrayOf(33, 160, 158, 133, 153, 144)
    private val RIGHT_EYE = intArrayOf(362, 385, 387, 263, 373, 380)

    fun compute(lm: List<NormalizedLandmark>, w: Int, h: Int): FaceMetrics {
        fun d(a: Int, b: Int) = hypot(
            (lm[a].x() - lm[b].x()) * w, (lm[a].y() - lm[b].y()) * h
        )
        fun ear(p: IntArray) = (d(p[1], p[5]) + d(p[2], p[4])) / (2f * d(p[0], p[3]))

        val ear = (ear(LEFT_EYE) + ear(RIGHT_EYE)) / 2f
        // Mouth: 13/14 inner lips (vertical), 78/308 mouth corners (horizontal)
        val mar = d(13, 14) / d(78, 308)
        // Pitch proxy: where the nose tip (1) sits between forehead (10) and chin (152).
        // Changes as the head tilts up/down. Calibrated per driver against a baseline.
        val fy = lm[10].y(); val cy = lm[152].y(); val ny = lm[1].y()
        val pitch = (ny - fy) / (cy - fy)
        return FaceMetrics(ear, mar, pitch)
    }
}
