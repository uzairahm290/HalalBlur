package com.halalblur.app.overlay

import android.graphics.Bitmap
import com.halalblur.app.ml.Box
import com.halalblur.app.ml.Gender

/** A region drawn on the overlay, in screen pixels. */
class Region(
    val box: Box,
    /** Velocity in screen pixels per second; the overlay extrapolates between analysed frames. */
    val vx: Float,
    val vy: Float,
    val blurred: Boolean,
    val cols: Int,
    val rows: Int,
    /** Mosaic cell colours, row-major; null when the region is not blurred. */
    val colors: IntArray?,
    /** Smoothly blurred low-resolution image of the region, stretched over [box]; used by the Blur style. */
    val image: Bitmap?,
    /** Body-outline mask (ALPHA_8) stretched over [box]; null means blur the whole box. */
    val mask: Bitmap?,
    val gender: Gender,
    val maleProbability: Float?,
    val trackId: Int,
    val explicit: Boolean = false,
)

class RenderState(
    val regions: List<Region>,
    val frameTimeNanos: Long,
    val sampleStep: Int,
    val debug: Boolean,
) {
    companion object {
        val EMPTY = RenderState(emptyList(), 0L, 4, false)
    }
}
