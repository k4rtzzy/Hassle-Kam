package com.xpanmode.app

import android.hardware.camera2.CaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.util.Rational
import kotlin.math.abs

/**
 * Per-camera metadata fallback helper (adapted from AGC's MetadataConverter).
 * Caches SENSOR_NEUTRAL_COLOR_POINT per lens ID and repairs degenerate AWB gains
 * (where some HALs report R=1.0 or B=1.0) or missing ColorSpaceTransform matrices.
 */
object MetadataFallback {
    private val lastNeutral = HashMap<String, FloatArray>()
    private val UNIT = floatArrayOf(1f, 1f, 1f)
    private val IDENTITY_CCM = floatArrayOf(
        1f, 0f, 0f,
        0f, 1f, 0f,
        0f, 0f, 1f
    )

    @Synchronized
    fun recordNeutral(lensId: String, neutral: Array<Rational>?): FloatArray {
        if (neutral != null && neutral.size >= 3) {
            val arr = floatArrayOf(
                neutral[0].toFloat().coerceAtLeast(1e-4f),
                neutral[1].toFloat().coerceAtLeast(1e-4f),
                neutral[2].toFloat().coerceAtLeast(1e-4f)
            )
            lastNeutral[lensId] = arr
            return arr
        }
        return lastNeutral[lensId] ?: UNIT
    }

    /** Extract safe RGGB gains, repairing degenerate 1.0 R/B values via cached neutral color point. */
    fun safeRggbGains(lensId: String, res: CaptureResult): FloatArray {
        val neutral = recordNeutral(lensId, res.get(CaptureResult.SENSOR_NEUTRAL_COLOR_POINT))
        val vec: RggbChannelVector? = res.get(CaptureResult.COLOR_CORRECTION_GAINS)
        if (vec == null) {
            return floatArrayOf(1f / neutral[0], 1f / neutral[1], 1f / neutral[1], 1f / neutral[2])
        }
        var r = vec.red
        val ge = vec.greenEven
        val go = vec.greenOdd
        var b = vec.blue
        if (abs(r - 1f) < 1e-4f && abs(neutral[0] - 1f) > 1e-3f) r = 1f / neutral[0]
        if (abs(b - 1f) < 1e-4f && abs(neutral[2] - 1f) > 1e-3f) b = 1f / neutral[2]
        return floatArrayOf(r, ge, go, b)
    }

    /** Extract 3x3 row-major ColorSpaceTransform, falling back to identity if missing. */
    fun safeColorTransform(res: CaptureResult): FloatArray {
        val t: ColorSpaceTransform = res.get(CaptureResult.COLOR_CORRECTION_TRANSFORM) ?: return IDENTITY_CCM.copyOf()
        val out = FloatArray(9)
        for (i in 0..8) {
            val row = i / 3
            val col = i % 3
            out[i] = t.getElement(col, row).toFloat()
        }
        return out
    }
}
