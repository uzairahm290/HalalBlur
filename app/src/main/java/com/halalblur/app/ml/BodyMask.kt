package com.halalblur.app.ml

import kotlin.math.max
import kotlin.math.min

/**
 * Turns a person-probability map into the blur mask for one region.
 *
 * Settings were tuned on 320 COCO people with hand-drawn outlines, sampled like a phone screen:
 * threshold 0.2, a 7% safety margin, square-padded input and a fall back to the full box when the
 * mask covers under 40% of it. That hid 99% of person pixels while blurring about a third less
 * background than a plain box.
 */
object BodyMask {
    const val THRESHOLD = 0.2f
    const val MARGIN = 0.07f
    const val FALLBACK_BELOW = 0.4f

    /**
     * @param prob n x n probabilities covering a square of side max(w, h) centred on the region.
     * @param head optional head box in region coordinates; always fully covered.
     * @return w x h mask, row-major.
     */
    fun build(prob: FloatArray, n: Int, w: Int, h: Int, head: Box? = null): BooleanArray {
        val side = max(w, h)
        val ox = (side - w) / 2
        val oy = (side - h) / 2
        var mask = BooleanArray(w * h)
        for (y in 0 until h) {
            val v = min(n - 1, (y + oy) * n / side)
            for (x in 0 until w) {
                val u = min(n - 1, (x + ox) * n / side)
                mask[y * w + x] = prob[v * n + u] > THRESHOLD
            }
        }
        mask = dilate(mask, w, h, max(1, (MARGIN * side).toInt()))
        if (mask.count { it } < FALLBACK_BELOW * w * h) mask.fill(true)
        if (head != null) addHead(mask, w, h, head)
        return mask
    }

    /** Marks the head box (region coordinates) as covered. */
    fun addHead(mask: BooleanArray, w: Int, h: Int, head: Box) {
        val x0 = head.left.toInt().coerceIn(0, w)
        val x1 = kotlin.math.ceil(head.right).toInt().coerceIn(0, w)
        val y0 = head.top.toInt().coerceIn(0, h)
        val y1 = kotlin.math.ceil(head.bottom).toInt().coerceIn(0, h)
        for (y in y0 until y1) for (x in x0 until x1) mask[y * w + x] = true
    }

    /** Nearest-neighbour resize, used to reuse a cached outline after the person's box changes size. */
    fun resize(m: BooleanArray, w0: Int, h0: Int, w1: Int, h1: Int): BooleanArray {
        if (w0 == w1 && h0 == h1) return m.copyOf()
        val out = BooleanArray(w1 * h1)
        for (y in 0 until h1) {
            val sy = min(h0 - 1, y * h0 / h1)
            for (x in 0 until w1) out[y * w1 + x] = m[sy * w0 + min(w0 - 1, x * w0 / w1)]
        }
        return out
    }

    /** Square dilation with radius r, separable, O(w * h). */
    fun dilate(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val tmp = BooleanArray(w * h)
        for (y in 0 until h) {
            var count = 0
            // Sliding window over [x - r, x + r].
            for (x in 0 until min(r, w)) if (m[y * w + x]) count++
            for (x in 0 until w) {
                val add = x + r
                if (add < w && m[y * w + add]) count++
                val rem = x - r - 1
                if (rem >= 0 && m[y * w + rem]) count--
                tmp[y * w + x] = count > 0
            }
        }
        val out = BooleanArray(w * h)
        for (x in 0 until w) {
            var count = 0
            for (y in 0 until min(r, h)) if (tmp[y * w + x]) count++
            for (y in 0 until h) {
                val add = y + r
                if (add < h && tmp[add * w + x]) count++
                val rem = y - r - 1
                if (rem >= 0 && tmp[rem * w + x]) count--
                out[y * w + x] = count > 0
            }
        }
        return out
    }
}
