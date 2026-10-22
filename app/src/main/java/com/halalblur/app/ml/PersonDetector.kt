package com.halalblur.app.ml

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.halalblur.app.settings.TileMode
import java.io.Closeable
import kotlin.math.max
import kotlin.math.min

/**
 * Full-body person detector: MediaPipe Object Detector with EfficientDet-Lite0 (COCO), "person" only.
 *
 * Runs on the GPU when possible. On a Galaxy A51 that took 105 ms per square input against 214 ms
 * on the CPU, and it leaves the CPU free for the face model running in parallel. If the GPU path
 * fails, it falls back to the 8-bit model on the CPU.
 *
 * The model input is square while a phone screen is more than twice as tall, so it can also run on
 * overlapping square tiles. With the thresholds below, on COCO photos placed on a phone screen, fully
 * missed people fell from 19.8% to 8.5% with about 0.04 false blurs per screen.
 */
class PersonDetector(private val context: Context) : Closeable {

    var usingGpu = false
        private set
    private var detector: ObjectDetector = create(gpu = true) ?: create(gpu = false)!!
    private var bitmap: Bitmap? = null
    private var nextTile = 0

    /** Number of tiles for the last frame size; lets the tracker know how long a tile cycle takes. */
    var tileCount = 0
        private set

    private fun create(gpu: Boolean): ObjectDetector? = try {
        val base = BaseOptions.builder()
            .setModelAssetPath(if (gpu) "efficientdet_lite0_float16.tflite" else "efficientdet_lite0_int8.tflite")
            .setDelegate(if (gpu) Delegate.GPU else Delegate.CPU)
            .build()
        val opts = ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.IMAGE)
            .setScoreThreshold(SCORE_THRESHOLD)
            .setMaxResults(25)
            // MediaPipe's GPU post-processing aborts the whole process when given a class allowlist,
            // so on the GPU the "person" filter is applied in run() instead.
            .apply { if (!gpu) setCategoryAllowlist(listOf("person")) }
            .build()
        ObjectDetector.createFromOptions(context, opts).also { usingGpu = gpu }
    } catch (e: Exception) {
        Log.w(TAG, "Could not create ${if (gpu) "GPU" else "CPU"} detector", e)
        null
    }

    fun detect(frame: Frame, tiles: TileMode, tileMinScore: Float = TILE_MIN_SCORE): List<PersonDetection> {
        val bmp = bitmap?.takeIf { it.width == frame.width && it.height == frame.height }
            ?: Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888).also {
                bitmap?.recycle()
                bitmap = it
            }
        bmp.setPixels(frame.pixels, 0, frame.width, 0, 0, frame.width, frame.height)

        val raw = ArrayList<PersonDetection>()
        run(bmp, 0, 0, raw)
        val all = tiles(frame.width, frame.height)
        tileCount = all.size
        val chosen = when (tiles) {
            TileMode.NONE -> emptyList()
            TileMode.ALL -> all
            TileMode.ROUND_ROBIN -> if (all.isEmpty()) emptyList() else listOf(all[nextTile++ % all.size])
        }
        for ((x, y, s) in chosen) {
            val tile = Bitmap.createBitmap(bmp, x, y, s, s)
            run(tile, x, y, raw, tileMinScore)
            tile.recycle()
        }

        val w = frame.width.toFloat()
        val h = frame.height.toFloat()
        val kept = nms(raw.map { it.box }, FloatArray(raw.size) { raw[it].score }, 0.5f).map { raw[it] }
        return mergeContained(kept).mapNotNull { d ->
            val box = d.box.clip(w, h)
            // Ignore slivers and boxes covering essentially the whole screen (usually UI false positives).
            if (box.width < 6f || box.height < 6f) return@mapNotNull null
            if (box.area > 0.92f * w * h) return@mapNotNull null
            PersonDetection(box, d.score)
        }
    }

    private fun run(bmp: Bitmap, ox: Int, oy: Int, out: MutableList<PersonDetection>, minScore: Float = SCORE_THRESHOLD) {
        val result = try {
            detector.detect(BitmapImageBuilder(bmp).build())
        } catch (e: Exception) {
            if (!usingGpu) throw e
            Log.w(TAG, "GPU detector failed, switching to CPU", e)
            detector.close()
            detector = create(gpu = false)!!
            detector.detect(BitmapImageBuilder(bmp).build())
        }
        for (d in result.detections()) {
            val c = d.categories().firstOrNull { it.categoryName() == "person" } ?: continue
            if (c.score() < minScore) continue
            val r = d.boundingBox()
            out += PersonDetection(Box(r.left + ox, r.top + oy, r.right + ox, r.bottom + oy), c.score())
        }
    }

    override fun close() {
        detector.close()
        bitmap?.recycle()
        bitmap = null
    }

    companion object {
        private const val TAG = "PersonDetector"
        const val SCORE_THRESHOLD = 0.25f

        /**
         * Tiles zoom in, which also makes non-people look like people. On COCO photos (with and without
         * people) placed on a phone screen, requiring 0.6 for tile-only detections kept false blurs near
         * the whole-screen-only level while still missing far fewer people.
         */
        const val TILE_MIN_SCORE = 0.6f

        /** Square tiles (side = short edge) along the long edge, overlapping by 25%. Returns (x, y, side). */
        fun tiles(width: Int, height: Int): List<Triple<Int, Int, Int>> {
            val side = min(width, height)
            val long = max(width, height)
            if (long - side < side / 4) return emptyList() // already close to square
            val out = ArrayList<Triple<Int, Int, Int>>()
            var pos = 0
            while (true) {
                out += if (height >= width) Triple(0, pos, side) else Triple(pos, 0, side)
                if (pos + side >= long) break
                pos = min(pos + (side * 0.75f).toInt(), long - side)
            }
            return out
        }
    }
}
