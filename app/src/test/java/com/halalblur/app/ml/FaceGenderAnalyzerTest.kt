package com.halalblur.app.ml

import ai.onnxruntime.OrtEnvironment
import java.io.File
import javax.imageio.ImageIO
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Runs the bundled ONNX models on the desktop JVM and checks them against results from
 * InsightFace's reference Python pipeline on the same images.
 */
class FaceGenderAnalyzerTest {

    private fun load(name: String): Frame {
        val img = ImageIO.read(javaClass.classLoader!!.getResource(name))
        val px = IntArray(img.width * img.height)
        img.getRGB(0, 0, img.width, img.height, px, 0, img.width)
        return Frame(img.width, img.height, px, 0L)
    }

    private fun genders(faces: List<Face>) =
        faces.sortedBy { it.box.left }.joinToString("") { if (it.maleLogit!! > 0) "M" else "F" }

    @Test
    fun groupPhotoFullResolution() {
        // maxInputSide 1280 = no downscaling, matching the reference run.
        val faces = analyzer.analyze(load("t1.jpg"), maxInputSide = 1280)
        assertEquals(6, faces.size)
        assertEquals("FFMMMF", genders(faces))
        // Reference logit differences (male - female) from the Python pipeline at full resolution.
        val expected = floatArrayOf(-5.96f, -3.61f, 9.04f, 4.00f, 4.82f, -6.41f)
        faces.sortedBy { it.box.left }.forEachIndexed { i, f ->
            assertEquals("face $i", expected[i], f.maleLogit!!, 0.15f)
        }
    }

    @Test
    fun groupPhotoPointSampledLikeTheScreenGrid() {
        // t1_d4.png = every 4th pixel of t1.jpg, exactly what ScreenSampler produces with step 4.
        val faces = analyzer.analyze(load("t1_d4.png"))
        assertEquals(6, faces.size)
        assertEquals("FFMMMF", genders(faces))
    }

    @Test
    fun downscaledDetectionInput() {
        val faces = analyzer.analyze(load("zidane.jpg"), maxInputSide = 640)
        assertEquals(2, faces.size)
        assertEquals("MM", genders(faces))
        assertTrue(faces.all { it.score > 0.5f })
    }

    companion object {
        private lateinit var analyzer: FaceGenderAnalyzer

        @BeforeClass @JvmStatic
        fun setUp() {
            val assets = listOf("src/main/assets", "app/src/main/assets").map(::File).first { it.isDirectory }
            analyzer = FaceGenderAnalyzer(
                OrtEnvironment.getEnvironment(),
                File(assets, "det_500m.onnx").readBytes(),
                File(assets, "genderage.onnx").readBytes(),
            )
        }

        @AfterClass @JvmStatic
        fun tearDown() = analyzer.close()
    }
}
