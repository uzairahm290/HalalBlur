package com.halalblur.app.ml

import ai.onnxruntime.OrtEnvironment
import java.io.File
import javax.imageio.ImageIO
import org.junit.Test

class TmpProbeTest {
    @Test
    fun probe() {
        val assets = File("src/main/assets")
        val env = OrtEnvironment.getEnvironment()
        val a = FaceGenderAnalyzer(env, File(assets, "det_500m.onnx").readBytes(), File(assets, "genderage.onnx").readBytes())
        val nn = NsfwDetector(env, File(assets, "nudenet_320n.onnx").readBytes())
        val img = ImageIO.read(javaClass.classLoader!!.getResource("tmp_tiktok.png"))
        val fw = 270; val fh = 600
        val px = IntArray(fw * fh)
        for (y in 0 until fh) for (x in 0 until fw) px[y * fw + x] = img.getRGB((x * img.width / fw), (y * img.height / fh))
        val frame = Frame(fw, fh, px, 0L)
        val fpx = IntArray(fw * fh) { i -> px[(i / fw) * fw + (fw - 1 - i % fw)] }
        val flipped = Frame(fw, fh, fpx, 0L)
        val faces = a.analyze(frame).sortedBy { it.box.top * 10 + it.box.left / 100 }
        fun p(l: Float) = "%.2f".format(1 / (1 + Math.exp(-l.toDouble())))
        for (f in faces) {
            val b = f.box
            val fb = Box(fw - b.right, b.top, fw - b.left, b.bottom)
            val scales = listOf(0.8f, 1.0f, 1.27f).map { k ->
                val w = b.width * k / 2; val h = b.height * k / 2
                a.classify(frame, listOf(Box(b.cx - w, b.cy - h, b.cx + w, b.cy + h)))[0]
            }
            val flip = a.classify(flipped, listOf(fb))[0]
            println("face at screen (%.0f,%.0f): base=%.2f p=%s | flip=%.2f p=%s | avg(base,flip)=%.2f | crop x1.2=%.2f x1.9=%.2f".format(
                b.cx * 4, b.cy * 4, f.maleLogit, p(f.maleLogit!!), flip, p(flip), (f.maleLogit!! + flip) / 2, scales[0], scales[2]))
        }
        for (side in listOf(480, 640)) {
            println("NudeNet faces long=$side:")
            nn.detect(frame, 0.2f, side).filter { it.label.startsWith("FACE") }.forEach {
                println("   ${it.label} %.2f at (%.0f,%.0f)".format(it.score, it.box.cx * 4, it.box.cy * 4))
            }
        }
        a.close(); nn.close()
    }
}
