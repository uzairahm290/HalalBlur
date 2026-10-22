package com.halalblur.app.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import java.io.Closeable
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Person segmentation for semantic blurring: MediaPipe selfie segmenter (256x256, 250 KB).
 * Of the three MediaPipe segmenters tested it was both the most accurate on COCO people
 * and the fastest. It costs about 88 ms per person on a Galaxy A51 CPU (its GPU path aborts
 * there), so callers should cache outlines rather than recompute them every frame.
 */
class PersonSegmenter(context: Context) : Closeable {

    private val segmenter = ImageSegmenter.createFromOptions(
        context,
        ImageSegmenter.ImageSegmenterOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("selfie_segmenter.tflite").build())
            .setRunningMode(RunningMode.IMAGE)
            .setOutputConfidenceMasks(true)
            .setOutputCategoryMask(false)
            .build(),
    )

    /** Segments the region (x, y, w, h) of [frame], padded to a square with black so the person is not squashed. */
    fun mask(frame: Frame, x: Int, y: Int, w: Int, h: Int): BooleanArray {
        val side = max(w, h)
        val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        square.eraseColor(Color.BLACK)
        square.setPixels(frame.pixels, y * frame.width + x, frame.width, (side - w) / 2, (side - h) / 2, w, h)
        try {
            val result = segmenter.segment(BitmapImageBuilder(square).build())
            val masks = result.confidenceMasks().orElse(null) ?: return BooleanArray(w * h) { true }
            val img = masks[0]
            val n = img.width
            val fb = ByteBufferExtractor.extract(img).order(ByteOrder.nativeOrder()).asFloatBuffer()
            val prob = FloatArray(n * img.height)
            fb.get(prob)
            masks.forEach { it.close() }
            return BodyMask.build(prob, n, w, h)
        } finally {
            square.recycle()
        }
    }

    override fun close() = segmenter.close()
}
