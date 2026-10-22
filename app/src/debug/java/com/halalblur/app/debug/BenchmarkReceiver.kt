package com.halalblur.app.debug

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.halalblur.app.ml.FaceGenderAnalyzer
import com.halalblur.app.ml.Frame

/** Debug-only model benchmark. Results go to logcat under the tag HalalBlurBench. */
class BenchmarkReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        this.intent = intent
        Thread({ runCatching { bench(app) }.onFailure { Log.e(TAG, "benchmark failed", it) } }, "bench").start()
    }

    private var intent: Intent? = null

    private fun bench(ctx: Context) {
        val photo = ctx.assets.open("bench.jpg").use { BitmapFactory.decodeStream(it) }
        // A 270x600 analysis frame (Balanced grid) with the photo as a feed post.
        val frame = Bitmap.createBitmap(270, 600, Bitmap.Config.ARGB_8888)
        Canvas(frame).apply {
            drawColor(Color.WHITE)
            drawBitmap(Bitmap.createScaledBitmap(photo, 270, 187, true), 0f, 75f, null)
        }
        val tile = Bitmap.createBitmap(frame, 0, 0, 270, 270)
        Log.i(TAG, "cores=${Runtime.getRuntime().availableProcessors()}")

        val only = intent?.getStringExtra("only")
        for ((model, delegate) in listOf(
            "efficientdet_lite0_int8.tflite" to Delegate.CPU,
            "efficientdet_lite0_float16.tflite" to Delegate.GPU,
            "efficientdet_lite2_int8.tflite" to Delegate.GPU,
        )) {
            if (only != null && only != "detector") continue
            runCatching {
                val d = ObjectDetector.createFromOptions(
                    ctx,
                    ObjectDetector.ObjectDetectorOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetPath(model).setDelegate(delegate).build())
                        .setRunningMode(RunningMode.IMAGE).setScoreThreshold(0.25f)
                        // MediaPipe's GPU post-processing aborts the process when given a class allowlist.
                        .apply { if (delegate == Delegate.CPU) setCategoryAllowlist(listOf("person")) }
                        .build(),
                )
                time("detector $model $delegate tile 270") { d.detect(BitmapImageBuilder(tile).build()) }
                time("detector $model $delegate full 270x600") { d.detect(BitmapImageBuilder(frame).build()) }
                d.close()
            }.onFailure { Log.w(TAG, "detector $model $delegate failed: ${it.message}") }
        }

        for (delegate in listOf(Delegate.CPU, Delegate.GPU)) {
            if (only != null && only != "segmenter") continue
            runCatching {
                val s = ImageSegmenter.createFromOptions(
                    ctx,
                    ImageSegmenter.ImageSegmenterOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetPath("selfie_segmenter.tflite").setDelegate(delegate).build())
                        .setRunningMode(RunningMode.IMAGE).setOutputConfidenceMasks(true).setOutputCategoryMask(false).build(),
                )
                val crop = BitmapImageBuilder(Bitmap.createBitmap(frame, 0, 75, 187, 187)).build()
                time("segmenter $delegate") { s.segment(crop).confidenceMasks().ifPresent { m -> m.forEach { it.close() } } }
                s.close()
            }.onFailure { Log.w(TAG, "segmenter $delegate failed: ${it.message}") }
        }

        if (only == null || only == "nsfw") {
            val px0 = IntArray(270 * 600).also { frame.getPixels(it, 0, 270, 0, 0, 270, 600) }
            val nf = Frame(270, 600, px0, 0)
            val model = ctx.assets.open("nudenet_320n.onnx").use { it.readBytes() }
            for (threads in listOf(2, 4)) {
                val o = OrtSession.SessionOptions().apply {
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    setIntraOpNumThreads(threads)
                }
                com.halalblur.app.ml.NsfwDetector(OrtEnvironment.getEnvironment(), model, o).use { d ->
                    time("nsfw 224x480 threads=$threads") { d.detect(nf) }
                }
            }
        }
        if (only != null && only != "faces") { Log.i(TAG, "done"); return }
        val px = IntArray(270 * 600).also { frame.getPixels(it, 0, 270, 0, 0, 270, 600) }
        val f = Frame(270, 600, px, 0)
        val det = ctx.assets.open("det_500m.onnx").use { it.readBytes() }
        val gen = ctx.assets.open("genderage.onnx").use { it.readBytes() }
        for ((threads, spin) in listOf(2 to true, 2 to false, 4 to false)) {
            val o = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(threads)
                if (!spin) addConfigEntry("session.intra_op.allow_spinning", "0")
            }
            FaceGenderAnalyzer(OrtEnvironment.getEnvironment(), det, gen, o).use { a ->
                time("faces threads=$threads spin=$spin") { a.analyze(f, 640) }
            }
        }
        Log.i(TAG, "done")
    }

    private fun time(label: String, block: () -> Unit) {
        repeat(3) { block() } // warm-up
        val n = 10
        val t = LongArray(n) { val s = System.nanoTime(); block(); System.nanoTime() - s }
        t.sort()
        Log.i(TAG, "%-48s median %.1f ms  min %.1f ms".format(label, t[n / 2] / 1e6, t[0] / 1e6))
    }

    companion object {
        private const val TAG = "HalalBlurBench"
    }
}
