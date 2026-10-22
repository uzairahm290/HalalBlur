package com.halalblur.app.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Face detection (InsightFace SCRFD-500M) followed by gender classification on each face.
 * The gender model is either HalalBlur's own FairFace-trained network (one male logit) or
 * InsightFace genderage (female, male, age); both take the same 96x96 0..255 RGB crop.
 *
 * Pre- and post-processing mirror InsightFace's reference Python code:
 *  - SCRFD: RGB, (x - 127.5) / 128, any input size that is a multiple of 32,
 *    3 strides (8, 16, 32) x 2 anchors, distance-to-edge box regression.
 *  - genderage: 96x96 RGB crop centred on the face, side = 1.5 x max(w, h),
 *    raw 0..255 values (normalisation is built into the graph). Output = [female, male, age/100].
 */
class FaceGenderAnalyzer(
    private val env: OrtEnvironment,
    detectorModel: ByteArray,
    genderModel: ByteArray,
    options: OrtSession.SessionOptions = defaultOptions(),
) : Closeable {

    private val detector = env.createSession(detectorModel, options)
    private val gender = env.createSession(genderModel, options)
    private val detInput = detector.inputNames.first()
    private val genderInput = gender.inputNames.first()

    private var detBuffer: FloatBuffer = allocate(1)
    private var genderBuffer: FloatBuffer = allocate(1)

    fun analyze(
        frame: Frame,
        maxInputSide: Int = 640,
        scoreThreshold: Float = 0.5f,
        classifyGender: Boolean = true,
        maxFaces: Int = 12,
    ): List<Face> {
        val boxes = ArrayList<Box>()
        val scores = ArrayList<Float>()
        detect(frame, maxInputSide, scoreThreshold, boxes, scores)
        if (boxes.isEmpty()) return emptyList()
        val keep = nms(boxes, scores.toFloatArray(), 0.4f).take(maxFaces)
        val faces = keep.map { boxes[it].clip(frame.width.toFloat(), frame.height.toFloat()) to scores[it] }
        val logits = if (classifyGender) classify(frame, faces.map { it.first }) else null
        return faces.mapIndexed { i, (b, s) -> Face(b, s, logits?.get(i)) }
    }

    private fun detect(frame: Frame, maxSide: Int, thr: Float, outBoxes: MutableList<Box>, outScores: MutableList<Float>) {
        val scale = min(1f, maxSide.toFloat() / max(frame.width, frame.height))
        val inW = (ceil(frame.width * scale / 32f).toInt() * 32).coerceAtLeast(32)
        val inH = (ceil(frame.height * scale / 32f).toInt() * 32).coerceAtLeast(32)
        val plane = inW * inH
        detBuffer = ensure(detBuffer, 3 * plane)
        val buf = detBuffer
        buf.clear()
        val arr = FloatArray(3 * plane) { PAD } // black padding, as in the reference letterbox
        val usedW = min(inW, floor(frame.width * scale).toInt())
        val usedH = min(inH, floor(frame.height * scale).toInt())
        val inv = 1f / scale
        val px = frame.pixels
        for (y in 0 until usedH) {
            val sy = min(frame.height - 1, (y * inv).toInt()) * frame.width
            val row = y * inW
            for (x in 0 until usedW) {
                val c = px[sy + min(frame.width - 1, (x * inv).toInt())]
                arr[row + x] = (((c shr 16) and 0xFF) - 127.5f) / 128f
                arr[plane + row + x] = (((c shr 8) and 0xFF) - 127.5f) / 128f
                arr[2 * plane + row + x] = ((c and 0xFF) - 127.5f) / 128f
            }
        }
        buf.put(arr).flip()

        OnnxTensor.createTensor(env, buf, longArrayOf(1, 3, inH.toLong(), inW.toLong())).use { input ->
            detector.run(mapOf(detInput to input)).use { result ->
                for ((k, stride) in STRIDES.withIndex()) {
                    val sc = (result.get(k) as OnnxTensor).floatBuffer
                    val bb = (result.get(k + 3) as OnnxTensor).floatBuffer
                    val fw = inW / stride
                    val n = sc.remaining()
                    for (i in 0 until n) {
                        val s = sc.get(i)
                        if (s < thr) continue
                        val cell = i / ANCHORS
                        val cx = (cell % fw) * stride.toFloat()
                        val cy = (cell / fw) * stride.toFloat()
                        outBoxes += Box(
                            (cx - bb.get(i * 4) * stride) * inv,
                            (cy - bb.get(i * 4 + 1) * stride) * inv,
                            (cx + bb.get(i * 4 + 2) * stride) * inv,
                            (cy + bb.get(i * 4 + 3) * stride) * inv,
                        )
                        outScores += s
                    }
                }
            }
        }
    }

    /** Returns male log-odds for each face box, computed in one batched run. */
    fun classify(frame: Frame, boxes: List<Box>): FloatArray {
        if (boxes.isEmpty()) return FloatArray(0)
        val n = boxes.size
        val plane = G * G
        genderBuffer = ensure(genderBuffer, n * 3 * plane)
        val arr = FloatArray(n * 3 * plane)
        for ((f, b) in boxes.withIndex()) {
            val base = f * 3 * plane
            val side = max(b.width, b.height) * 1.5f
            val s = side / G // source pixels per crop pixel
            val ox = b.cx - (G / 2f) * s
            val oy = b.cy - (G / 2f) * s
            for (v in 0 until G) for (u in 0 until G) {
                val c = bilinear(frame, ox + u * s, oy + v * s)
                val o = base + v * G + u
                arr[o] = ((c shr 16) and 0xFF).toFloat()
                arr[plane + o] = ((c shr 8) and 0xFF).toFloat()
                arr[2 * plane + o] = (c and 0xFF).toFloat()
            }
        }
        val buf = genderBuffer
        buf.clear()
        buf.put(arr).flip()
        OnnxTensor.createTensor(env, buf, longArrayOf(n.toLong(), 3, G.toLong(), G.toLong())).use { input ->
            gender.run(mapOf(genderInput to input)).use { result ->
                val out = (result.get(0) as OnnxTensor).floatBuffer
                val width = out.remaining() / n
                // HalalBlur's own model outputs one male logit; InsightFace's outputs [female, male, age/100].
                return if (width == 1) FloatArray(n) { out.get(it) } else FloatArray(n) { out.get(it * width + 1) - out.get(it * width) }
            }
        }
    }

    override fun close() {
        detector.close()
        gender.close()
    }

    companion object {
        private val STRIDES = intArrayOf(8, 16, 32)
        private const val ANCHORS = 2
        private const val G = 96
        private const val PAD = -127.5f / 128f

        fun defaultOptions(threads: Int = 2): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(threads)
        }

        private fun allocate(n: Int): FloatBuffer =
            ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

        private fun ensure(b: FloatBuffer, n: Int): FloatBuffer = if (b.capacity() >= n) b else allocate(n)

        /** Bilinear sample matching OpenCV warpAffine (pixel centres on integers, black outside). */
        private fun bilinear(f: Frame, x: Float, y: Float): Int {
            val x0 = floor(x).toInt()
            val y0 = floor(y).toInt()
            val ax = x - x0
            val ay = y - y0
            var r = 0f
            var g = 0f
            var bl = 0f
            for (dy in 0..1) for (dx in 0..1) {
                val w = (if (dx == 0) 1 - ax else ax) * (if (dy == 0) 1 - ay else ay)
                if (w == 0f) continue
                val xx = x0 + dx
                val yy = y0 + dy
                if (xx < 0 || yy < 0 || xx >= f.width || yy >= f.height) continue
                val c = f.pixels[yy * f.width + xx]
                r += w * ((c shr 16) and 0xFF)
                g += w * ((c shr 8) and 0xFF)
                bl += w * (c and 0xFF)
            }
            return (0xFF shl 24) or ((r + 0.5f).toInt().coerceIn(0, 255) shl 16) or
                ((g + 0.5f).toInt().coerceIn(0, 255) shl 8) or (bl + 0.5f).toInt().coerceIn(0, 255)
        }
    }
}
