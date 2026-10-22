package com.halalblur.app.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class NsfwHit(val box: Box, val label: String, val score: Float)

/**
 * Explicit-content detector: NudeNet v3 "320n" (YOLOv8n, 18 body-region classes), on ONNX Runtime.
 *
 * Differences from the official NudeNet Python package, both measured on COCO photos:
 *  - Input is RGB. The official code swaps channels twice and feeds BGR; with RGB the model found
 *    234 of 309 reference faces instead of 191, so RGB is what it was trained on.
 *  - Input keeps the frame's shape (224x480 for a portrait phone) instead of padding to a 320x320
 *    square. At the same cost this found 78% of faces in phone-shaped frames instead of 52%.
 */
class NsfwDetector(
    private val env: OrtEnvironment,
    model: ByteArray,
    options: OrtSession.SessionOptions = FaceGenderAnalyzer.defaultOptions(),
) : Closeable {

    private val session = env.createSession(model, options)
    private val input = session.inputNames.first()

    /** All detections above [minScore], any class, after class-agnostic NMS (IoU 0.45). */
    fun detect(frame: Frame, minScore: Float = 0.25f, longSide: Int = 480): List<NsfwHit> {
        val (inW, inH) = inputSize(frame.width, frame.height, longSide)
        val plane = inW * inH
        val arr = FloatArray(3 * plane)
        // Bilinear resize with OpenCV's INTER_LINEAR pixel-centre convention.
        val sx = frame.width.toFloat() / inW
        val sy = frame.height.toFloat() / inH
        for (y in 0 until inH) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (frame.height - 1).toFloat())
            val y0 = floor(fy).toInt()
            val y1 = min(y0 + 1, frame.height - 1)
            val wy = fy - y0
            for (x in 0 until inW) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (frame.width - 1).toFloat())
                val x0 = floor(fx).toInt()
                val x1 = min(x0 + 1, frame.width - 1)
                val wx = fx - x0
                val p = frame.pixels
                val a = p[y0 * frame.width + x0]
                val b = p[y0 * frame.width + x1]
                val c = p[y1 * frame.width + x0]
                val d = p[y1 * frame.width + x1]
                val o = y * inW + x
                for (ch in 0 until 3) {
                    val sh = 16 - 8 * ch
                    val top = ((a shr sh) and 0xFF) * (1 - wx) + ((b shr sh) and 0xFF) * wx
                    val bot = ((c shr sh) and 0xFF) * (1 - wx) + ((d shr sh) and 0xFF) * wx
                    arr[ch * plane + o] = (top * (1 - wy) + bot * wy) / 255f
                }
            }
        }
        val buf = ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(arr).flip()

        val boxes = ArrayList<Box>()
        val scores = ArrayList<Float>()
        val classes = ArrayList<Int>()
        OnnxTensor.createTensor(env, buf, longArrayOf(1, 3, inH.toLong(), inW.toLong())).use { t ->
            session.run(mapOf(input to t)).use { r ->
                val out = (r.get(0) as OnnxTensor).floatBuffer // [1, 22, N], channel-major
                val n = out.remaining() / (4 + LABELS.size)
                val kx = frame.width.toFloat() / inW
                val ky = frame.height.toFloat() / inH
                for (i in 0 until n) {
                    var best = 0
                    var bs = -1f
                    for (c in LABELS.indices) {
                        val s = out.get((4 + c) * n + i)
                        if (s > bs) {
                            bs = s
                            best = c
                        }
                    }
                    if (bs < minScore) continue
                    val cx = out.get(i)
                    val cy = out.get(n + i)
                    val w = out.get(2 * n + i)
                    val h = out.get(3 * n + i)
                    boxes += Box((cx - w / 2) * kx, (cy - h / 2) * ky, (cx + w / 2) * kx, (cy + h / 2) * ky)
                        .clip(frame.width.toFloat(), frame.height.toFloat())
                    scores += bs
                    classes += best
                }
            }
        }
        return nms(boxes, scores.toFloatArray(), 0.45f).map { NsfwHit(boxes[it], LABELS[classes[it]], scores[it]) }
    }

    override fun close() = session.close()

    companion object {
        val LABELS = listOf(
            "FEMALE_GENITALIA_COVERED", "FACE_FEMALE", "BUTTOCKS_EXPOSED", "FEMALE_BREAST_EXPOSED",
            "FEMALE_GENITALIA_EXPOSED", "MALE_BREAST_EXPOSED", "ANUS_EXPOSED", "FEET_EXPOSED",
            "BELLY_COVERED", "FEET_COVERED", "ARMPITS_COVERED", "ARMPITS_EXPOSED", "FACE_MALE",
            "BELLY_EXPOSED", "MALE_GENITALIA_EXPOSED", "ANUS_COVERED", "FEMALE_BREAST_COVERED", "BUTTOCKS_COVERED",
        )

        /** Exposed intimate parts. */
        val STANDARD = setOf(
            "FEMALE_BREAST_EXPOSED", "FEMALE_GENITALIA_EXPOSED", "MALE_GENITALIA_EXPOSED", "BUTTOCKS_EXPOSED", "ANUS_EXPOSED",
        )

        /** Also covered intimate areas, exposed belly and exposed male chest. */
        val STRICT = STANDARD + setOf(
            "FEMALE_BREAST_COVERED", "BUTTOCKS_COVERED", "FEMALE_GENITALIA_COVERED", "ANUS_COVERED",
            "BELLY_EXPOSED", "MALE_BREAST_EXPOSED",
        )

        /** Input size with the frame's aspect ratio, long side [longSide], both sides multiples of 32. */
        fun inputSize(w: Int, h: Int, longSide: Int): Pair<Int, Int> {
            val short = max(160, ((min(w, h).toFloat() / max(w, h) * longSide / 32f).roundToInt()) * 32)
            return if (h >= w) short to longSide else longSide to short
        }
    }
}
