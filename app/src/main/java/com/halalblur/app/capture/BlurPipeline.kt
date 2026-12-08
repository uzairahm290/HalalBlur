package com.halalblur.app.capture

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.halalblur.app.R
import com.halalblur.app.ml.BodyMask
import com.halalblur.app.ml.Box
import com.halalblur.app.ml.FaceGenderAnalyzer
import com.halalblur.app.ml.Frame
import com.halalblur.app.ml.Gender
import com.halalblur.app.ml.NsfwDetector
import com.halalblur.app.ml.NsfwHit
import com.halalblur.app.ml.PersonDetector
import com.halalblur.app.ml.PersonSegmenter
import com.halalblur.app.overlay.Region
import com.halalblur.app.overlay.RenderState
import com.halalblur.app.settings.BlurShape
import com.halalblur.app.settings.BlurStyle
import com.halalblur.app.settings.BlurTarget
import com.halalblur.app.settings.NsfwMode
import com.halalblur.app.settings.Settings
import com.halalblur.app.track.BlurPolicy
import com.halalblur.app.track.SceneCut
import com.halalblur.app.track.SubjectFusion
import com.halalblur.app.track.Track
import com.halalblur.app.track.Tracker
import java.io.Closeable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Person detection, face gender classification, tracking and blur decisions for one frame. Not thread-safe. */
class BlurPipeline(private val context: Context) : Closeable {

    class Timing(val personMs: Float, val faceMs: Float, val segmentMs: Float, val people: Int, val faces: Int, val nsfwMs: Float, val nsfwHits: Int)

    // SCRFD's graph declares 640x640 output shapes; other input sizes are valid but log a warning per frame.
    private val env = OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR, "halalblur")
    private val faceAnalyzer = FaceGenderAnalyzer(
        env,
        context.assets.open("det_500m.onnx").use { it.readBytes() },
        context.assets.open("genderage.onnx").use { it.readBytes() },
        sessionOptions(),
    )
    private val personDetector = PersonDetector(context)
    private val segmenter = PersonSegmenter(context)

    // Explicit-content detection is the heaviest model, so it runs on its own thread on the latest frame
    // whenever the previous run has finished, and its hits are applied to whatever frames follow.
    private val nsfwDetector = NsfwDetector(env, context.assets.open("nudenet_320n.onnx").use { it.readBytes() }, sessionOptions())
    private val nsfwThread = Executors.newSingleThreadExecutor { r -> Thread(r, "halalblur-nsfw") }
    private var nsfwJob: java.util.concurrent.Future<*>? = null
    @Volatile private var nsfwHits: List<NsfwHit> = emptyList()
    @Volatile private var nsfwHitsTime = 0L
    @Volatile private var nsfwMs = 0f
    @Volatile private var generation = 0
    private var nsfwFailed = false // only touched on nsfwThread
    private val tracker = Tracker()
    private val sceneCut = SceneCut()

    // Faces run on their own thread while the body detector runs on the caller's thread.
    private val faceThread = Executors.newSingleThreadExecutor { r -> Thread(r, "halalblur-faces") }
    var lastTiming = Timing(0f, 0f, 0f, 0, 0, 0f, 0)
        private set

    private fun sessionOptions(): OrtSession.SessionOptions {
        // Default CPU provider only. The XNNPACK provider aborted the whole process during session
        // creation on a Galaxy A51 (Android 13), and native aborts cannot be caught from Kotlin.
        val o = OrtSession.SessionOptions()
        o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        o.setIntraOpNumThreads(2)
        return o
    }

    val bodyOnGpu get() = personDetector.usingGpu

    private class CachedMask(val mask: BooleanArray, val w: Int, val h: Int, val timeNanos: Long)
    private val maskCache = HashMap<Int, CachedMask>()

    /** Size the smooth blur averages a region down to: 16 px (lightest) to 5 px (heaviest) on the short side. */
    private var blurShortSide = 10f
    private var avgFrameNanos = 200_000_000.0

    fun reset() {
        forgetScene()
        sceneCut.reset()
    }

    /** Drops everything known about what is on screen, including any explicit-content run still in flight. */
    private fun forgetScene() {
        tracker.reset()
        maskCache.clear()
        generation++
        nsfwHits = emptyList()
    }

    /** [baseCellPx] is the mosaic cell size at the default strength; the strength setting scales it. */
    fun process(frame: Frame, settings: Settings, step: Int, baseCellPx: Float): RenderState {
        val cellPx = baseCellPx * (0.6f + 0.9f * settings.blurStrength)
        blurShortSide = 16f - 11f * settings.blurStrength
        val perf = settings.performance
        val needGender = settings.target != BlurTarget.EVERYONE || settings.showDebug
        val t0 = System.nanoTime()
        if (sceneCut.isCut(frame)) {
            // New video or app: drop old people so their blur disappears immediately.
            forgetScene()
        }
        scheduleNsfw(frame, settings.nsfw)
        val faceJob = faceThread.submit<Pair<List<com.halalblur.app.ml.Face>, Long>> {
            val f = faceAnalyzer.analyze(frame, perf.maxFaceInputSide, 0.5f, needGender)
            f to System.nanoTime()
        }
        val strict = settings.strictness
        val persons = personDetector.detect(frame, perf.tiles, strict.tileScore)
        val t1 = System.nanoTime()
        val (faces, tFaces) = faceJob.get()

        val subjects = SubjectFusion.fuse(persons, faces, frame.width, frame.height)
        // A person seen only in one tile is re-detected once per tile cycle; keep their track alive that long.
        val cycle = if (perf.tiles == com.halalblur.app.settings.TileMode.ROUND_ROBIN) personDetector.tileCount + 1 else 2
        tracker.maxMissedNanos = maxOf(600_000_000L, (cycle * avgFrameNanos).toLong())
        tracker.highScore = strict.newPersonScore
        val tracks = tracker.update(subjects, frame.timeNanos)
        val looseHits = applyNsfw(tracks, frame.timeNanos, settings.nsfw)

        val t2 = System.nanoTime()
        // Outlines are expensive on mid-range CPUs: refresh at most MAX_NEW_OUTLINES per frame, largest people
        // first, and reuse each track's outline for up to OUTLINE_MAX_AGE. Without an outline the whole box is blurred.
        val live = tracks.map { it.id }.toHashSet()
        maskCache.keys.retainAll(live)
        val refresh = if (settings.shape == BlurShape.OUTLINE) {
            tracks.filter { shouldBlur(it, settings) }
                .filter { (maskCache[it.id]?.let { c -> frame.timeNanos - c.timeNanos } ?: Long.MAX_VALUE) > OUTLINE_MAX_AGE }
                .sortedByDescending { it.box.area }
                .take(MAX_NEW_OUTLINES).map { it.id }.toHashSet()
        } else {
            maskCache.clear()
            emptySet()
        }

        val regions = ArrayList<Region>(tracks.size)
        for (t in tracks) {
            val blur = shouldBlur(t, settings)
            if (!blur && !settings.showDebug) continue
            regions += buildRegion(frame, t, blur, step, cellPx, settings.style, settings.shape == BlurShape.OUTLINE, t.id in refresh)
        }
        // Explicit regions with no tracked person around them (close-ups, crops): blur the region itself.
        for ((k, hit) in looseHits.withIndex()) {
            val b = hit.box
            val g = 0.35f * max(b.width, b.height)
            val t = Track(-1 - k, Box(b.left - g, b.top - g, b.right + g, b.bottom + g).clip(frame.width.toFloat(), frame.height.toFloat()), frame.timeNanos)
            t.explicit = true
            regions += buildRegion(frame, t, true, step, cellPx, settings.style, outline = false, refresh = false)
        }
        val t3 = System.nanoTime()
        avgFrameNanos = 0.8 * avgFrameNanos + 0.2 * (t3 - t0)
        lastTiming = Timing((t1 - t0) / 1e6f, (tFaces - t0) / 1e6f, (t3 - t2) / 1e6f, persons.size, faces.size, nsfwMs, nsfwHits.size)
        return RenderState(regions, frame.timeNanos, step, settings.showDebug)
    }

    private fun scheduleNsfw(frame: Frame, mode: NsfwMode) {
        if (mode == NsfwMode.OFF) {
            nsfwHits = emptyList()
            return
        }
        if (nsfwJob?.isDone == false) return
        val gen = generation
        nsfwJob = nsfwThread.submit {
            try {
                val s = System.nanoTime()
                val hits = nsfwDetector.detect(frame, mode.minScore)
                    .filter { it.label in (if (mode == NsfwMode.STRICT) NsfwDetector.STRICT else NsfwDetector.STANDARD) }
                nsfwMs = (System.nanoTime() - s) / 1e6f
                if (gen == generation) {
                    nsfwHits = hits
                    nsfwHitsTime = frame.timeNanos
                }
            } catch (e: Throwable) {
                // A Future keeps the exception to itself, so report it here, once rather than every frame.
                if (!nsfwFailed) {
                    nsfwFailed = true
                    Log.e("BlurPipeline", "Explicit-content detection failed", e)
                    PipelineStatus.update { it.copy(error = context.getString(R.string.error_nsfw_failed)) }
                }
            }
        }
    }

    /** Marks tracks that contain an explicit hit; returns hits that no tracked person covers. */
    private fun applyNsfw(tracks: List<Track>, now: Long, mode: NsfwMode): List<NsfwHit> {
        if (mode == NsfwMode.OFF || now - nsfwHitsTime > NSFW_MAX_AGE) return emptyList()
        val loose = ArrayList<NsfwHit>()
        for (hit in nsfwHits) {
            val hb = hit.box
            val owner = tracks.filter { t ->
                val iw = min(hb.right, t.box.right) - max(hb.left, t.box.left)
                val ih = min(hb.bottom, t.box.bottom) - max(hb.top, t.box.top)
                iw > 0 && ih > 0 && iw * ih >= 0.5f * hb.area
            }
            if (owner.isEmpty()) loose += hit else owner.forEach { it.explicit = true }
        }
        return loose
    }

    private fun shouldBlur(t: Track, s: Settings): Boolean = BlurPolicy.shouldBlur(t, s)

    private fun buildRegion(
        f: Frame, t: Track, blur: Boolean, step: Int, cellPx: Float, style: BlurStyle, outline: Boolean, refresh: Boolean,
    ): Region {
        // Pad so hair, hands and motion blur at the edges stay covered.
        val b = t.box
        val pad = 0.05f * max(b.width, b.height) + 3f
        val fb = Box(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad).clip(f.width.toFloat(), f.height.toFloat())
        // Snap to whole frame pixels so the mask lines up with the box exactly.
        val x0 = fb.left.toInt()
        val y0 = fb.top.toInt()
        val x1 = ceil(fb.right).toInt().coerceAtMost(f.width)
        val y1 = ceil(fb.bottom).toInt().coerceAtMost(f.height)
        val ib = Box(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat())
        val screen = Box(ib.left * step, ib.top * step, ib.right * step, ib.bottom * step)

        var cols = 1
        var rows = 1
        var colors: IntArray? = null
        var mask: Bitmap? = null
        var image: Bitmap? = null
        if (blur) {
            if (style == BlurStyle.MOSAIC) {
                cols = max(1, ceil(screen.width / cellPx).toInt())
                rows = max(1, ceil(screen.height / cellPx).toInt())
            }
            if (style == BlurStyle.BLUR) {
                image = smoothBlur(f, x0, y0, x1 - x0, y1 - y0)
                colors = IntArray(1) // drawn from image instead
            } else {
                colors = mosaic(f, ib, cols, rows, darken = style == BlurStyle.SOLID)
            }
            val w = x1 - x0
            val h = y1 - y0
            if (outline && w >= 8 && h >= 8) {
                if (refresh) maskCache[t.id] = CachedMask(segmenter.mask(f, x0, y0, w, h), w, h, f.timeNanos)
                val cached = maskCache[t.id]
                if (cached != null) {
                    val m = BodyMask.resize(cached.mask, cached.w, cached.h, w, h)
                    t.face?.let { BodyMask.addHead(m, w, h, SubjectFusion.headRegion(it).offset(-x0.toFloat(), -y0.toFloat())) }
                    if (m.any { !it }) mask = toAlphaBitmap(m, w, h) // a full mask is just the box
                }
            }
        }
        return Region(
            box = screen,
            vx = t.vx * step,
            vy = t.vy * step,
            blurred = blur,
            cols = cols,
            rows = rows,
            colors = colors,
            image = image,
            mask = mask,
            gender = t.gender,
            maleProbability = t.maleProbability,
            trackId = t.id,
            explicit = t.explicit,
        )
    }

    /**
     * Strong, smooth blur: average the region down to about [blurShortSide] pixels on its short side,
     * soften that with two box-blur passes, and let the overlay stretch it back up with bilinear filtering.
     * Each small pixel spans tens of screen pixels, so faces and bodies become unrecognisable.
     */
    private fun smoothBlur(f: Frame, x0: Int, y0: Int, w: Int, h: Int): Bitmap {
        val scale = max(1f, min(w, h) / blurShortSide)
        val sw = max(1, (w / scale).toInt())
        val sh = max(1, (h / scale).toInt())
        val r = FloatArray(sw * sh)
        val g = FloatArray(sw * sh)
        val b = FloatArray(sw * sh)
        for (j in 0 until sh) for (i in 0 until sw) {
            val ax = x0 + i * w / sw
            val bx = max(ax + 1, x0 + (i + 1) * w / sw)
            val ay = y0 + j * h / sh
            val by = max(ay + 1, y0 + (j + 1) * h / sh)
            var rr = 0
            var gg = 0
            var bb = 0
            var n = 0
            for (y in ay until min(by, f.height)) for (x in ax until min(bx, f.width)) {
                val c = f.pixels[y * f.width + x]
                rr += (c shr 16) and 0xFF
                gg += (c shr 8) and 0xFF
                bb += c and 0xFF
                n++
            }
            if (n == 0) n = 1
            r[j * sw + i] = rr.toFloat() / n
            g[j * sw + i] = gg.toFloat() / n
            b[j * sw + i] = bb.toFloat() / n
        }
        repeat(2) {
            boxBlur(r, sw, sh)
            boxBlur(g, sw, sh)
            boxBlur(b, sw, sh)
        }
        val px = IntArray(sw * sh) { k ->
            (0xFF shl 24) or (r[k].toInt().coerceIn(0, 255) shl 16) or
                (g[k].toInt().coerceIn(0, 255) shl 8) or b[k].toInt().coerceIn(0, 255)
        }
        return Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888)
    }

    /** 3x3 box blur with clamped edges, in place. */
    private fun boxBlur(a: FloatArray, w: Int, h: Int) {
        val t = FloatArray(a.size)
        for (y in 0 until h) for (x in 0 until w) {
            t[y * w + x] = (a[y * w + max(0, x - 1)] + a[y * w + x] + a[y * w + min(w - 1, x + 1)]) / 3f
        }
        for (y in 0 until h) for (x in 0 until w) {
            a[y * w + x] = (t[max(0, y - 1) * w + x] + t[y * w + x] + t[min(h - 1, y + 1) * w + x]) / 3f
        }
    }

    private fun toAlphaBitmap(m: BooleanArray, w: Int, h: Int): Bitmap {
        val bytes = ByteArray(w * h) { if (m[it]) -1 else 0 }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        // ALPHA_8 rows may be padded; copy row by row through an aligned buffer.
        val stride = bmp.rowBytes
        val buf = java.nio.ByteBuffer.allocate(stride * h)
        for (y in 0 until h) {
            buf.position(y * stride)
            buf.put(bytes, y * w, w)
        }
        buf.rewind()
        bmp.copyPixelsFromBuffer(buf)
        return bmp
    }

    /** Average colour of each cell, sampled from the real content under the region. */
    private fun mosaic(f: Frame, b: Box, cols: Int, rows: Int, darken: Boolean): IntArray {
        val out = IntArray(cols * rows)
        val cw = b.width / cols
        val ch = b.height / rows
        val px = f.pixels
        for (j in 0 until rows) for (i in 0 until cols) {
            val x0 = (b.left + i * cw).toInt().coerceIn(0, f.width - 1)
            val x1 = min(f.width, max(x0 + 1, (b.left + (i + 1) * cw).toInt()))
            val y0 = (b.top + j * ch).toInt().coerceIn(0, f.height - 1)
            val y1 = min(f.height, max(y0 + 1, (b.top + (j + 1) * ch).toInt()))
            var r = 0
            var g = 0
            var bl = 0
            var n = 0
            var y = y0
            while (y < y1) {
                var x = x0
                val row = y * f.width
                while (x < x1) {
                    val c = px[row + x]
                    r += (c shr 16) and 0xFF
                    g += (c shr 8) and 0xFF
                    bl += c and 0xFF
                    n++
                    x += 2
                }
                y += 2
            }
            if (n == 0) n = 1
            val k = if (darken) 0.55f else 1f
            out[j * cols + i] = (0xFF shl 24) or
                (((r / n) * k).toInt() shl 16) or (((g / n) * k).toInt() shl 8) or ((bl / n) * k).toInt()
        }
        return out
    }

    override fun close() {
        // A running inference cannot be interrupted, and freeing its model mid-run can crash the process,
        // so both worker threads must finish first.
        faceThread.shutdown()
        nsfwThread.shutdown()
        awaitFinished(faceThread)
        awaitFinished(nsfwThread)
        nsfwDetector.close()
        personDetector.close()
        segmenter.close()
        faceAnalyzer.close()
    }

    /** Waits even if this thread was interrupted (that is how the service stops it), then restores the flag. */
    private fun awaitFinished(executor: ExecutorService) {
        var interrupted = Thread.interrupted()
        while (true) {
            try {
                if (executor.awaitTermination(1, TimeUnit.SECONDS)) break
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    companion object {
        private const val MAX_NEW_OUTLINES = 2
        private const val NSFW_MAX_AGE = 1_500_000_000L
        private const val OUTLINE_MAX_AGE = 500_000_000L
    }
}
