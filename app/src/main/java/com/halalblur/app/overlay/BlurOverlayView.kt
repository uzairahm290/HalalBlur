package com.halalblur.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import com.halalblur.app.capture.ScreenSampler
import com.halalblur.app.ml.Gender

/**
 * Full-screen, non-touchable view that paints a mosaic over each blurred person.
 *
 * After drawing, it clears one pixel in every step x step block (the same grid the
 * [ScreenSampler] reads). Those pixels let the analyser keep seeing the real content beneath
 * the blur. At 1 in 16 pixels (step 4) they are too sparse to reveal anything to the viewer.
 */
@SuppressLint("ViewConstructor")
class BlurOverlayView(context: Context) : View(context) {

    private var state: RenderState = RenderState.EMPTY
    private val loc = IntArray(2)
    private val density = resources.displayMetrics.density

    private val cellPaint = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
    private val imagePaint = Paint().apply { isFilterBitmap = true }
    private val clipPath = Path()
    private val rect = RectF()
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * density
        isFakeBoldText = true
    }

    private var holeStep = 0
    private val holePaint = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
    private val holeMatrix = Matrix()

    // Keeps only the part of the mosaic inside the body outline; filtering smooths the upscaled mask edge.
    private val maskPaint = Paint().apply {
        isFilterBitmap = true
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    fun setState(s: RenderState) {
        state = s
        invalidate()
    }

    private fun ensureHoleShader(step: Int) {
        if (step == holeStep) return
        holeStep = step
        val tile = Bitmap.createBitmap(step, step, Bitmap.Config.ARGB_8888)
        val o = ScreenSampler.offset(step)
        tile.setPixel(o, o, Color.BLACK) // opaque in the mask = cleared on screen
        holePaint.shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    override fun onDraw(canvas: Canvas) {
        val s = state
        if (s.regions.isEmpty()) return
        getLocationOnScreen(loc)
        val now = System.nanoTime()
        val dt = ((now - s.frameTimeNanos) / 1e9f).coerceIn(0f, MAX_EXTRAPOLATION_S)
        var moving = false

        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        val radius = 10f * density
        for (r in s.regions) {
            if (!r.blurred && !s.debug) continue
            if (r.vx != 0f || r.vy != 0f) moving = true
            val left = r.box.left + r.vx * dt - loc[0]
            val top = r.box.top + r.vy * dt - loc[1]
            val w = r.box.width
            val h = r.box.height
            rect.set(left, top, left + w, top + h)

            val colors = r.colors
            if (r.blurred && colors != null) {
                val mask = r.mask
                val restoreTo = if (mask != null) {
                    canvas.saveLayer(rect, null)
                } else {
                    canvas.save().also {
                        clipPath.rewind()
                        clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
                        canvas.clipPath(clipPath)
                    }
                }
                val image = r.image
                val cw = w / r.cols
                val ch = h / r.rows
                if (image != null && !image.isRecycled) {
                    canvas.drawBitmap(image, null, rect, imagePaint)
                } else for (j in 0 until r.rows) {
                    val y0 = top + j * ch
                    for (i in 0 until r.cols) {
                        cellPaint.color = colors[j * r.cols + i]
                        val x0 = left + i * cw
                        // +1 px overlap hides seams between cells.
                        canvas.drawRect(x0, y0, x0 + cw + 1f, y0 + ch + 1f, cellPaint)
                    }
                }
                if (mask != null && !mask.isRecycled) canvas.drawBitmap(mask, null, rect, maskPaint)
                canvas.restoreToCount(restoreTo)
            }

            if (s.debug) drawDebug(canvas, r)
        }

        ensureHoleShader(s.sampleStep)
        // Align the hole grid with absolute screen coordinates.
        holeMatrix.setTranslate(-(loc[0].mod(s.sampleStep)).toFloat(), -(loc[1].mod(s.sampleStep)).toFloat())
        holePaint.shader?.setLocalMatrix(holeMatrix)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), holePaint)
        canvas.restoreToCount(layer)

        if (moving && dt < MAX_EXTRAPOLATION_S) postInvalidateOnAnimation()
    }

    private fun drawDebug(canvas: Canvas, r: Region) {
        val color = when {
            r.blurred -> Color.rgb(214, 69, 65)
            else -> Color.rgb(46, 160, 98)
        }
        boxPaint.color = color
        canvas.drawRoundRect(rect, 6f * density, 6f * density, boxPaint)
        val g = when (r.gender) {
            Gender.FEMALE -> "F"
            Gender.MALE -> "M"
            Gender.UNKNOWN -> "?"
        }
        val p = r.maleProbability?.let { " m=%.2f".format(it) } ?: ""
        val label = if (r.explicit) "#${r.trackId} NSFW" else "#${r.trackId} $g$p"
        val tw = labelText.measureText(label)
        val th = labelText.textSize
        labelBg.color = color
        val ly = (rect.top - th - 6f * density).coerceAtLeast(0f)
        canvas.drawRect(rect.left, ly, rect.left + tw + 8f * density, ly + th + 6f * density, labelBg)
        canvas.drawText(label, rect.left + 4f * density, ly + th + 1f * density, labelText)
    }

    companion object {
        private const val MAX_EXTRAPOLATION_S = 0.25f
    }
}
