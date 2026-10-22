package com.halalblur.app.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyMaskTest {

    /** Probability map of a centred vertical "body" occupying the middle third of a square. */
    private fun body(n: Int) = FloatArray(n * n) { i ->
        val x = i % n
        if (x in n / 3 until 2 * n / 3) 0.9f else 0.05f
    }

    @Test
    fun keepsBodyDropsBackgroundWithMargin() {
        val w = 50
        val h = 100 // tall region; probability square spans 100 x 100 centred on it
        val m = BodyMask.build(body(64), 64, w, h)
        // Body spans x 33..66 of the square = 8..41 of the region; margin is 7 px.
        assertTrue(m[50 * w + 25])
        assertTrue(m[50 * w + 3]) // inside the safety margin
        assertFalse(m[50 * w + 49] && m[50 * w + 0]) // not everything
    }

    @Test
    fun fallsBackToBoxWhenMaskIsTooSmall() {
        val n = 64
        val tiny = FloatArray(n * n).also { it[32 * n + 32] = 0.9f }
        val m = MaskCount.count(BodyMask.build(tiny, n, 80, 80))
        assertEquals(80 * 80, m)
    }

    @Test
    fun headIsAlwaysCovered() {
        val n = 64
        val m = BodyMask.build(body(n), n, 100, 100, head = Box(0f, 0f, 10f, 10f))
        assertTrue(m[5 * 100 + 5])
    }

    @Test
    fun dilationGrowsBySquareRadius() {
        val w = 9
        val m = BooleanArray(w * w).also { it[4 * w + 4] = true }
        val d = BodyMask.dilate(m, w, w, 2)
        assertEquals(25, d.count { it })
        assertTrue(d[2 * w + 2] && d[6 * w + 6])
        assertFalse(d[1 * w + 4])
    }

    @Test
    fun partialBoxesFromTilesMergeIntoOnePerson() {
        val full = PersonDetection(Box(0f, 0f, 100f, 300f), 0.6f)
        val upper = PersonDetection(Box(5f, 0f, 95f, 140f), 0.8f)
        val other = PersonDetection(Box(200f, 0f, 300f, 300f), 0.7f)
        val merged = mergeContained(listOf(upper, full, other))
        assertEquals(2, merged.size)
        val person = merged.first { it.box.left < 150f }
        assertEquals(Box(0f, 0f, 100f, 300f), person.box)
        assertEquals(0.8f, person.score, 0f)
    }

    @Test
    fun tilesCoverTallScreenWithOverlap() {
        val t = PersonDetector.tiles(360, 800)
        assertEquals(0, t.first().second)
        assertEquals(800 - 360, t.last().second)
        assertEquals(3, t.size)
        t.zipWithNext().forEach { (a, b) -> assertTrue("tiles must overlap", b.second < a.second + 360) }
        assertTrue(PersonDetector.tiles(360, 400).isEmpty())
    }
}

private object MaskCount {
    fun count(m: BooleanArray) = m.count { it }
}
