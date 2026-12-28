package com.wakeguard.app.engine

import com.google.mediapipe.tasks.components.containers.Category
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import java.util.Optional
import kotlin.math.hypot

/** Converts MediaPipe's 478 face landmarks into [FaceMetrics]. */
object LandmarkMath {
    // EAR point order: outer corner, upper1, upper2, inner corner, lower2, lower1
    private val LEFT_EYE = intArrayOf(33, 160, 158, 133, 153, 144)
    private val RIGHT_EYE = intArrayOf(362, 385, 387, 263, 373, 380)

    fun compute(lm: List<NormalizedLandmark>, w: Int, h: Int, blink: Float = -1f, jaw: Float = -1f): FaceMetrics {
        fun d(a: Int, b: Int) = hypot(
            (lm[a].x() - lm[b].x()) * w, (lm[a].y() - lm[b].y()) * h
        )
        fun ear(p: IntArray) = (d(p[1], p[5]) + d(p[2], p[4])) / (2f * d(p[0], p[3]))

        val ear = (ear(LEFT_EYE) + ear(RIGHT_EYE)) / 2f
        // Mouth: 13/14 inner lips (vertical), 78/308 mouth corners (horizontal)
        val mar = d(13, 14) / d(78, 308)
        // Pitch proxy: where the nose tip (1) sits between forehead (10) and chin (152).
        val fy = lm[10].y(); val cy = lm[152].y(); val ny = lm[1].y()
        val pitch = (ny - fy) / (cy - fy)
        return FaceMetrics(ear, mar, pitch, blink, jaw)
    }

    /** The jawOpen blendshape score (0 closed .. 1 wide open), or -1 if unavailable. */
    fun jawOpenScore(shapes: Optional<List<List<Category>>>): Float {
        val list = shapes.orElse(null)?.firstOrNull() ?: return -1f
        return list.firstOrNull { it.categoryName() == "jawOpen" }?.score() ?: -1f
    }

    /** Average of the eyeBlinkLeft/Right blendshape scores, or -1 if unavailable. */
    fun blinkScore(shapes: Optional<List<List<Category>>>): Float {
        val list = shapes.orElse(null)?.firstOrNull() ?: return -1f
        var l = -1f; var r = -1f
        for (c in list) when (c.categoryName()) {
            "eyeBlinkLeft" -> l = c.score()
            "eyeBlinkRight" -> r = c.score()
        }
        return if (l < 0f || r < 0f) -1f else (l + r) / 2f
    }
}
