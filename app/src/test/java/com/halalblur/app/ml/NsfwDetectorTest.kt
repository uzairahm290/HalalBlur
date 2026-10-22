package com.halalblur.app.ml

import ai.onnxruntime.OrtEnvironment
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks the Kotlin NudeNet port against the Python reference (RGB input, 480x320 for this photo).
 * Uses an ordinary group photo: only faces and a covered chest are detected, which is enough to
 * verify decoding, class order and box scaling.
 */
class NsfwDetectorTest {
    @Test
    fun matchesPythonReferenceOnGroupPhoto() {
        val img = ImageIO.read(javaClass.classLoader!!.getResource("t1.jpg"))
        val px = IntArray(img.width * img.height)
        img.getRGB(0, 0, img.width, img.height, px, 0, img.width)
        val assets = listOf("src/main/assets", "app/src/main/assets").map(::File).first { it.isDirectory }
        assertEquals(480 to 320, NsfwDetector.inputSize(img.width, img.height, 480))
        assertEquals(224 to 480, NsfwDetector.inputSize(270, 600, 480))

        NsfwDetector(OrtEnvironment.getEnvironment(), File(assets, "nudenet_320n.onnx").readBytes()).use { d ->
            val hits = d.detect(Frame(img.width, img.height, px, 0)).sortedBy { it.box.left }
            // Python reference: label, score, left
            val ref = listOf(
                Triple("FEMALE_BREAST_COVERED", 0.312f, 0f), Triple("FACE_FEMALE", 0.801f, 62f),
                Triple("FACE_FEMALE", 0.527f, 276f), Triple("FACE_MALE", 0.499f, 453f),
                Triple("FACE_FEMALE", 0.539f, 739f), Triple("FACE_MALE", 0.685f, 902f),
                Triple("FEMALE_BREAST_COVERED", 0.31f, 1087f), Triple("FACE_FEMALE", 0.766f, 1122f),
            )
            assertEquals(hits.joinToString { "${it.label} ${it.score}" }, ref.size, hits.size)
            hits.zip(ref).forEach { (h, r) ->
                assertEquals(r.first, h.label)
                assertEquals(r.first, r.second, h.score, 0.05f)
                assertTrue("${h.label} left ${h.box.left} vs ${r.third}", kotlin.math.abs(h.box.left - r.third) < 8f)
            }
            assertTrue(hits.none { it.label in NsfwDetector.STANDARD })
        }
    }
}
