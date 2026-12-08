package com.halalblur.app.capture

import com.halalblur.app.ml.Box
import com.halalblur.app.ml.Frame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlurEffectsTest {
    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()

    private fun frame(w: Int, h: Int, color: (x: Int, y: Int) -> Int) =
        Frame(w, h, IntArray(w * h) { color(it % w, it / w) }, 0L)

    @Test
    fun mosaicCellsTakeTheColourUnderThem() {
        val f = frame(40, 20) { x, _ -> if (x < 20) red else blue }
        assertArrayEquals(intArrayOf(red, blue), BlurEffects.mosaic(f, Box(0f, 0f, 40f, 20f), 2, 1, darken = false))
    }

    @Test
    fun solidStyleDarkensTheAverage() {
        val f = frame(8, 8) { _, _ -> red }
        assertArrayEquals(intArrayOf(0xFF8C0000.toInt()), BlurEffects.mosaic(f, Box(0f, 0f, 8f, 8f), 1, 1, darken = true))
    }

    @Test
    fun smoothBlurShrinksTheShortSide() {
        val p = BlurEffects.smooth(frame(40, 80) { _, _ -> blue }, 0, 0, 40, 80, 10f)
        assertEquals(10, p.width)
        assertEquals(20, p.height)
        assertTrue(p.argb.all { it == blue })
    }

    @Test
    fun smoothBlurRemovesFineDetail() {
        val stripes = frame(64, 64) { x, _ -> if (x % 2 == 0) red else blue }
        val p = BlurEffects.smooth(stripes, 0, 0, 64, 64, 8f)
        // Every output pixel is the same even mix of the two colours.
        assertEquals(1, p.argb.distinct().size)
        assertEquals(127, (p.argb[0] shr 16) and 0xFF)
        assertEquals(127, p.argb[0] and 0xFF)
    }
}
