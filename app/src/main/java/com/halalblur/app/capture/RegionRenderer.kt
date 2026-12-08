package com.halalblur.app.capture

import android.graphics.Bitmap
import com.halalblur.app.ml.BodyMask
import com.halalblur.app.ml.Box
import com.halalblur.app.ml.Frame
import com.halalblur.app.ml.PersonSegmenter
import com.halalblur.app.overlay.Region
import com.halalblur.app.settings.BlurStyle
import com.halalblur.app.track.SubjectFusion
import com.halalblur.app.track.Track
import kotlin.math.ceil
import kotlin.math.max

/** Turns tracked people into the regions the overlay draws, caching body outlines between frames. Not thread-safe. */
internal class RegionRenderer(private val segmenter: PersonSegmenter) {

    /** How blurred regions look in one frame. [mosaicCellPx] is in screen pixels, [blurShortSide] in blurred-image pixels. */
    class Look(val style: BlurStyle, val mosaicCellPx: Float, val blurShortSide: Float)

    private class CachedMask(val mask: BooleanArray, val w: Int, val h: Int, val timeNanos: Long)
    private val maskCache = HashMap<Int, CachedMask>()

    fun clearOutlines() = maskCache.clear()

    /** Forgets the outlines of people who are no longer tracked. */
    fun retainOutlines(tracks: List<Track>) {
        maskCache.keys.retainAll(tracks.mapTo(HashSet()) { it.id })
    }

    /**
     * Outlines are expensive on mid-range CPUs: refresh at most MAX_NEW_OUTLINES per frame, largest people
     * first, and reuse each track's outline for up to OUTLINE_MAX_AGE. Without an outline the whole box is blurred.
     */
    fun outlinesToRefresh(blurred: List<Track>, now: Long): Set<Int> =
        blurred.filter { (maskCache[it.id]?.let { c -> now - c.timeNanos } ?: Long.MAX_VALUE) > OUTLINE_MAX_AGE }
            .sortedByDescending { it.box.area }
            .take(MAX_NEW_OUTLINES).mapTo(HashSet()) { it.id }

    /** @param step screen pixels per frame pixel. */
    fun render(f: Frame, t: Track, blur: Boolean, step: Int, look: Look, outline: Boolean, refresh: Boolean): Region {
        // Pad so hair, hands and motion blur at the edges stay covered.
        val b = t.box
        val pad = 0.05f * max(b.width, b.height) + 3f
        val fb = Box(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad).clip(f.width.toFloat(), f.height.toFloat())
        // Snap to whole frame pixels so the mask lines up with the box exactly.
        val x0 = fb.left.toInt()
        val y0 = fb.top.toInt()
        val x1 = ceil(fb.right).toInt().coerceAtMost(f.width)
        val y1 = ceil(fb.bottom).toInt().coerceAtMost(f.height)
        val ib = Box(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat())
        val screen = Box(ib.left * step, ib.top * step, ib.right * step, ib.bottom * step)

        var cols = 1
        var rows = 1
        var colors: IntArray? = null
        var mask: Bitmap? = null
        var image: Bitmap? = null
        if (blur) {
            if (look.style == BlurStyle.MOSAIC) {
                cols = max(1, ceil(screen.width / look.mosaicCellPx).toInt())
                rows = max(1, ceil(screen.height / look.mosaicCellPx).toInt())
            }
            if (look.style == BlurStyle.BLUR) {
                val p = BlurEffects.smooth(f, x0, y0, x1 - x0, y1 - y0, look.blurShortSide)
                image = Bitmap.createBitmap(p.argb, p.width, p.height, Bitmap.Config.ARGB_8888)
                colors = IntArray(1) // drawn from image instead
            } else {
                colors = BlurEffects.mosaic(f, ib, cols, rows, darken = look.style == BlurStyle.SOLID)
            }
            val w = x1 - x0
            val h = y1 - y0
            if (outline && w >= 8 && h >= 8) {
                if (refresh) maskCache[t.id] = CachedMask(segmenter.mask(f, x0, y0, w, h), w, h, f.timeNanos)
                val cached = maskCache[t.id]
                if (cached != null) {
                    val m = BodyMask.resize(cached.mask, cached.w, cached.h, w, h)
                    t.face?.let { BodyMask.addHead(m, w, h, SubjectFusion.headRegion(it).offset(-x0.toFloat(), -y0.toFloat())) }
                    if (m.any { !it }) mask = toAlphaBitmap(m, w, h) // a full mask is just the box
                }
            }
        }
        return Region(
            box = screen,
            vx = t.vx * step,
            vy = t.vy * step,
            blurred = blur,
            cols = cols,
            rows = rows,
            colors = colors,
            image = image,
            mask = mask,
            gender = t.gender,
            maleProbability = t.maleProbability,
            trackId = t.id,
            explicit = t.explicit,
        )
    }

    private fun toAlphaBitmap(m: BooleanArray, w: Int, h: Int): Bitmap {
        val bytes = ByteArray(w * h) { if (m[it]) -1 else 0 }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        // ALPHA_8 rows may be padded; copy row by row through an aligned buffer.
        val stride = bmp.rowBytes
        val buf = java.nio.ByteBuffer.allocate(stride * h)
        for (y in 0 until h) {
            buf.position(y * stride)
            buf.put(bytes, y * w, w)
        }
        buf.rewind()
        bmp.copyPixelsFromBuffer(buf)
        return bmp
    }

    private companion object {
        const val MAX_NEW_OUTLINES = 2
        const val OUTLINE_MAX_AGE = 500_000_000L
    }
}
