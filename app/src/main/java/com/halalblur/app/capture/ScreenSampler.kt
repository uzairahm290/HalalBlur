package com.halalblur.app.capture

import android.media.Image
import com.halalblur.app.ml.Frame

/**
 * Reduces a full-resolution screen capture to the analysis grid by reading one pixel per
 * [step] x [step] block, at offset [offset(step)]. The overlay keeps exactly these pixels
 * transparent, so the samples always show the real content underneath the blur. Without
 * this the detector would only see its own mosaic and lose track of the people it hides.
 */
class ScreenSampler {
    private var row = ByteArray(0)

    fun sample(image: Image, step: Int, timeNanos: Long): Frame {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val o = offset(step)
        val outW = (image.width - 1 - o) / step + 1
        val outH = (image.height - 1 - o) / step + 1
        val pixels = IntArray(outW * outH)
        val rowBytes = minOf(rowStride, buffer.capacity())
        if (row.size < rowBytes) row = ByteArray(rowBytes)
        for (j in 0 until outH) {
            val y = j * step + o
            val start = y * rowStride
            val len = minOf(rowBytes, buffer.capacity() - start)
            buffer.position(start)
            buffer.get(row, 0, len)
            var p = o * pixelStride
            val stepBytes = step * pixelStride
            val base = j * outW
            for (i in 0 until outW) {
                // RGBA_8888 byte order.
                val r = row[p].toInt() and 0xFF
                val g = row[p + 1].toInt() and 0xFF
                val b = row[p + 2].toInt() and 0xFF
                pixels[base + i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                p += stepBytes
            }
        }
        buffer.rewind()
        return Frame(outW, outH, pixels, timeNanos)
    }

    companion object {
        fun offset(step: Int) = step / 2
    }
}
