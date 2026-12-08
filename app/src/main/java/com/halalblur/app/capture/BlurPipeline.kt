package com.halalblur.app.capture

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import com.halalblur.app.R
import com.halalblur.app.ml.Box
import com.halalblur.app.ml.FaceGenderAnalyzer
import com.halalblur.app.ml.Frame
import com.halalblur.app.ml.NsfwDetector
import com.halalblur.app.ml.NsfwHit
import com.halalblur.app.ml.PersonDetector
import com.halalblur.app.ml.PersonSegmenter
import com.halalblur.app.overlay.Region
import com.halalblur.app.overlay.RenderState
import com.halalblur.app.settings.BlurShape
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
    private val renderer = RegionRenderer(segmenter)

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

    private var avgFrameNanos = 200_000_000.0

    fun reset() {
        forgetScene()
        sceneCut.reset()
    }

    /** Drops everything known about what is on screen, including any explicit-content run still in flight. */
    private fun forgetScene() {
        tracker.reset()
        renderer.clearOutlines()
        generation++
        nsfwHits = emptyList()
    }

    /** [baseCellPx] is the mosaic cell size at the default strength; the strength setting scales it. */
    fun process(frame: Frame, settings: Settings, step: Int, baseCellPx: Float): RenderState {
        val look = RegionRenderer.Look(
            style = settings.style,
            mosaicCellPx = baseCellPx * (0.6f + 0.9f * settings.blurStrength),
            // The smooth blur averages a region down to 16 px (lightest) to 5 px (heaviest) on the short side.
            blurShortSide = 16f - 11f * settings.blurStrength,
        )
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
        // Once per frame, after explicit flags are set: record who may now be left unblurred.
        tracks.forEach { BlurPolicy.updateCleared(it, settings) }
        val outline = settings.shape == BlurShape.OUTLINE
        val refresh = if (outline) {
            renderer.retainOutlines(tracks)
            renderer.outlinesToRefresh(tracks.filter { BlurPolicy.shouldBlur(it, settings) }, frame.timeNanos)
        } else {
            renderer.clearOutlines()
            emptySet()
        }

        val regions = ArrayList<Region>(tracks.size)
        for (t in tracks) {
            val blur = BlurPolicy.shouldBlur(t, settings)
            if (!blur && !settings.showDebug) continue
            regions += renderer.render(frame, t, blur, step, look, outline, t.id in refresh)
        }
        // Explicit regions with no tracked person around them (close-ups, crops): blur the region itself.
        for ((k, hit) in looseHits.withIndex()) {
            val b = hit.box
            val g = 0.35f * max(b.width, b.height)
            val t = Track(-1 - k, Box(b.left - g, b.top - g, b.right + g, b.bottom + g).clip(frame.width.toFloat(), frame.height.toFloat()), frame.timeNanos)
            t.explicit = true
            regions += renderer.render(frame, t, true, step, look, outline = false, refresh = false)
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
        private const val NSFW_MAX_AGE = 1_500_000_000L
    }
}
