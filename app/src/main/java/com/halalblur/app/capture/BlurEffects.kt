package com.halalblur.app.capture

import com.halalblur.app.ml.Box
import com.halalblur.app.ml.Frame
import kotlin.math.max
import kotlin.math.min

/** The pixel maths behind the blur styles. Plain Kotlin, so it can be unit-tested on the JVM. */
internal object BlurEffects {

    class Pixels(val width: Int, val height: Int, val argb: IntArray)

    /**
     * Strong, smooth blur: average the region down to about [shortSide] pixels on its short side,
     * soften that with two box-blur passes, and let the overlay stretch it back up with bilinear filtering.
     * Each small pixel spans tens of screen pixels, so faces and bodies become unrecognisable.
     */
    fun smooth(f: Frame, x0: Int, y0: Int, w: Int, h: Int, shortSide: Float): Pixels {
        val scale = max(1f, min(w, h) / shortSide)
        val sw = max(1, (w / scale).toInt())
        val sh = max(1, (h / scale).toInt())
        val r = FloatArray(sw * sh)
        val g = FloatArray(sw * sh)
        val b = FloatArray(sw * sh)
        for (j in 0 until sh) for (i in 0 until sw) {
            val ax = x0 + i * w / sw
            val bx = max(ax + 1, x0 + (i + 1) * w / sw)
            val ay = y0 + j * h / sh
            val by = max(ay + 1, y0 + (j + 1) * h / sh)
            var rr = 0
            var gg = 0
            var bb = 0
            var n = 0
            for (y in ay until min(by, f.height)) for (x in ax until min(bx, f.width)) {
                val c = f.pixels[y * f.width + x]
                rr += (c shr 16) and 0xFF
                gg += (c shr 8) and 0xFF
                bb += c and 0xFF
                n++
            }
            if (n == 0) n = 1
            r[j * sw + i] = rr.toFloat() / n
            g[j * sw + i] = gg.toFloat() / n
            b[j * sw + i] = bb.toFloat() / n
        }
        repeat(2) {
            boxBlur(r, sw, sh)
            boxBlur(g, sw, sh)
            boxBlur(b, sw, sh)
        }
        val px = IntArray(sw * sh) { k ->
            (0xFF shl 24) or (r[k].toInt().coerceIn(0, 255) shl 16) or
                (g[k].toInt().coerceIn(0, 255) shl 8) or b[k].toInt().coerceIn(0, 255)
        }
        return Pixels(sw, sh, px)
    }

    /** 3x3 box blur with clamped edges, in place. */
    private fun boxBlur(a: FloatArray, w: Int, h: Int) {
        val t = FloatArray(a.size)
        for (y in 0 until h) for (x in 0 until w) {
            t[y * w + x] = (a[y * w + max(0, x - 1)] + a[y * w + x] + a[y * w + min(w - 1, x + 1)]) / 3f
        }
        for (y in 0 until h) for (x in 0 until w) {
            a[y * w + x] = (t[max(0, y - 1) * w + x] + t[y * w + x] + t[min(h - 1, y + 1) * w + x]) / 3f
        }
    }

    /** Average colour of each cell, sampled from the real content under the region. */
    fun mosaic(f: Frame, b: Box, cols: Int, rows: Int, darken: Boolean): IntArray {
        val out = IntArray(cols * rows)
        val cw = b.width / cols
        val ch = b.height / rows
        val px = f.pixels
        for (j in 0 until rows) for (i in 0 until cols) {
            val x0 = (b.left + i * cw).toInt().coerceIn(0, f.width - 1)
            val x1 = min(f.width, max(x0 + 1, (b.left + (i + 1) * cw).toInt()))
            val y0 = (b.top + j * ch).toInt().coerceIn(0, f.height - 1)
            val y1 = min(f.height, max(y0 + 1, (b.top + (j + 1) * ch).toInt()))
            var r = 0
            var g = 0
            var bl = 0
            var n = 0
            var y = y0
            while (y < y1) {
                var x = x0
                val row = y * f.width
                while (x < x1) {
                    val c = px[row + x]
                    r += (c shr 16) and 0xFF
                    g += (c shr 8) and 0xFF
                    bl += c and 0xFF
                    n++
                    x += 2
                }
                y += 2
            }
            if (n == 0) n = 1
            val k = if (darken) 0.55f else 1f
            out[j * cols + i] = (0xFF shl 24) or
                (((r / n) * k).toInt() shl 16) or (((g / n) * k).toInt() shl 8) or ((bl / n) * k).toInt()
        }
        return out
    }
}
