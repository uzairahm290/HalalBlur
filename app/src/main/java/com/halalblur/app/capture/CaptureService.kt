package com.halalblur.app.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Display
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.halalblur.app.MainActivity
import com.halalblur.app.R
import com.halalblur.app.overlay.BlurAccessibilityService
import com.halalblur.app.overlay.OverlayController
import com.halalblur.app.overlay.OverlayMode
import com.halalblur.app.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Foreground service that owns the screen capture (MediaProjection), the analysis thread and the overlay.
 *
 * Capture runs at full display resolution so the sampler can read the exact pixels the overlay leaves
 * uncovered. Only a sparse grid of pixels is read; nothing is stored or sent anywhere.
 */
class CaptureService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var reader: ImageReader? = null
    private var readerThread: HandlerThread? = null
    private var worker: Thread? = null
    @Volatile private var running = false
    @Volatile private var pendingSize: Point? = null
    private lateinit var overlay: OverlayController
    private lateinit var display: Display
    private var width = 0
    private var height = 0
    private var dpi = 0

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            val size = realSize()
            if (size.x != width || size.y != height) {
                width = size.x
                height = size.y
                overlay.resize(width, height)
                pendingSize = size // applied on the worker thread
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SettingsStore.init(this)
        overlay = OverlayController(applicationContext)
        display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY

        // Android 14+: the service must already be in the foreground before the projection is obtained.
        startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RESULT_DATA, Intent::class.java) }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val mp = data?.let { runCatching { mpm.getMediaProjection(code, it) }.getOrNull() }
        if (mp == null) {
            PipelineStatus.update { it.copy(running = false, error = "Screen capture permission was not granted.") }
            stopSelf()
            return START_NOT_STICKY
        }
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post { stopSelf() }
            }
        }, main)

        startCapture(mp)
        return START_NOT_STICKY
    }

    private fun startCapture(mp: MediaProjection) {
        val size = realSize()
        width = size.x
        height = size.y
        dpi = resources.configuration.densityDpi

        val mode = overlay.attach(display, width, height)
        if (mode == OverlayMode.NONE) {
            stopWithoutOverlay()
            return
        }
        readerThread = HandlerThread("capture-reader").also { it.start() }
        val r = newReader(width, height)
        reader = r
        virtualDisplay = mp.createVirtualDisplay(
            "HalalBlur", width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null,
        )
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, main)

        running = true
        PipelineStatus.update { PipelineStatus(running = true, overlayMode = mode) }
        worker = Thread(::analysisLoop, "halalblur-analysis").apply {
            priority = Thread.NORM_PRIORITY + 1
            start()
        }

        // Re-attach the overlay if the accessibility service is switched on or off while running.
        scope.launch {
            BlurAccessibilityService.instance.drop(1).collect {
                val m = overlay.attach(display, width, height)
                PipelineStatus.update { s -> s.copy(overlayMode = m) }
                if (m == OverlayMode.NONE) stopWithoutOverlay()
            }
        }
    }

    /** Capturing with nothing to draw on would report "on" while blurring nothing, so stop and say why. */
    private fun stopWithoutOverlay() {
        val message = getString(R.string.error_no_overlay)
        PipelineStatus.update { it.copy(running = false, error = message) }
        // The user is probably in another app, where the in-app error cannot be seen.
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        stopSelf()
    }

    private fun newReader(w: Int, h: Int): ImageReader =
        ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2).also { r ->
            // Frames are pulled by the analysis loop; the listener only needs to exist.
            r.setOnImageAvailableListener({}, Handler(readerThread!!.looper))
        }

    private fun analysisLoop() {
        val pipeline = try {
            BlurPipeline(applicationContext)
        } catch (e: Throwable) {
            Log.e(TAG, "Model loading failed", e)
            PipelineStatus.update { it.copy(error = "Could not load AI models: ${e.message}") }
            main.post { stopSelf() }
            return
        }
        val sampler = ScreenSampler()
        val cellPx = resources.displayMetrics.density * MOSAIC_CELL_DP
        var lastStart = 0L
        var fpsWindowStart = System.nanoTime()
        var fpsFrames = 0
        var lastPerformance = SettingsStore.state.value.performance
        var lastStrictness = SettingsStore.state.value.strictness
        var lastTarget = SettingsStore.state.value.target

        try {
            while (running) {
                pendingSize?.let { applyResize(it); pipeline.reset() }

                val settings = SettingsStore.state.value
                if (settings.performance != lastPerformance || settings.strictness != lastStrictness || settings.target != lastTarget) {
                    // Re-decide everyone under the new settings.
                    lastPerformance = settings.performance
                    lastStrictness = settings.strictness
                    lastTarget = settings.target
                    pipeline.reset()
                }
                val step = settings.performance.sampleStep
                val wait = settings.performance.minFrameIntervalMs - (System.nanoTime() - lastStart) / 1_000_000
                if (wait > 0) Thread.sleep(wait)

                val image = try {
                    reader?.acquireLatestImage()
                } catch (e: IllegalStateException) {
                    null
                }
                if (image == null) {
                    Thread.sleep(8)
                    continue
                }
                lastStart = System.nanoTime()
                val frame = try {
                    sampler.sample(image, step, lastStart)
                } finally {
                    image.close()
                }

                val state = pipeline.process(frame, settings, step, cellPx)
                main.post { if (running) overlay.render(state) }

                fpsFrames++
                val now = System.nanoTime()
                val t = pipeline.lastTiming
                if (now - fpsWindowStart > 1_000_000_000L) {
                    val fps = fpsFrames * 1e9f / (now - fpsWindowStart)
                    fpsWindowStart = now
                    fpsFrames = 0
                    val blurredCount = state.regions.count { r -> r.blurred }
                    Log.i(
                        STATS_TAG,
                        "fps=%.1f body=%.0fms(%s) faces=%.0fms outline=%.0fms nsfw=%.0fms(%d hits) frame=%.0fms people=%d faces=%d blurred=%d grid=%dx%d %s".format(
                            fps, t.personMs, if (pipeline.bodyOnGpu) "gpu" else "cpu", t.faceMs, t.segmentMs, t.nsfwMs, t.nsfwHits, (now - lastStart) / 1e6f,
                            t.people, t.faces, blurredCount, frame.width, frame.height, settings.performance,
                        ),
                    )
                    PipelineStatus.update {
                        it.copy(
                            fps = fps,
                            personMs = t.personMs,
                            faceMs = t.faceMs,
                            segmentMs = t.segmentMs,
                            bodyOnGpu = pipeline.bodyOnGpu,
                            totalMs = (now - lastStart) / 1e6f,
                            people = t.people,
                            faces = t.faces,
                            blurred = state.regions.count { r -> r.blurred },
                            frameSize = "${frame.width}x${frame.height}",
                        )
                    }
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Throwable) {
            Log.e(TAG, "Analysis loop failed", e)
            PipelineStatus.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
            main.post { stopSelf() }
        } finally {
            pipeline.close()
        }
    }

    /** Rotation or resolution change: resize the virtual display in place (Android 14+ forbids creating a second one). */
    private fun applyResize(size: Point) {
        pendingSize = null
        val old = reader
        val r = newReader(size.x, size.y)
        virtualDisplay?.resize(size.x, size.y, dpi)
        virtualDisplay?.surface = r.surface
        reader = r
        old?.close()
    }

    @Suppress("DEPRECATION")
    private fun realSize(): Point = Point().also { display.getRealSize(it) }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CaptureService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_blur)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, getString(R.string.stop), stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        worker?.interrupt()
        runCatching { worker?.join(1500) }
        runCatching { getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener) }
        overlay.detach()
        virtualDisplay?.release()
        reader?.close()
        readerThread?.quitSafely()
        projection?.stop()
        projection = null
        PipelineStatus.update { it.copy(running = false, fps = 0f, blurred = 0) }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CaptureService"
        private const val STATS_TAG = "HalalBlurStats"
        private const val CHANNEL_ID = "capture"
        private const val NOTIFICATION_ID = 7
        private const val MOSAIC_CELL_DP = 16f
        const val ACTION_START = "com.halalblur.app.START"
        const val ACTION_STOP = "com.halalblur.app.STOP"
        const val EXTRA_RESULT_CODE = "code"
        const val EXTRA_RESULT_DATA = "data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            context.startForegroundService(
                Intent(context, CaptureService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_RESULT_CODE, resultCode)
                    .putExtra(EXTRA_RESULT_DATA, data),
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, CaptureService::class.java).setAction(ACTION_STOP))
        }
    }
}
