package com.halalblur.app.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as LP

enum class OverlayMode(val label: String) {
    ACCESSIBILITY("Full-strength (accessibility overlay)"),
    APP("Standard (app overlay, 80% opacity)"),
    NONE("No overlay permission"),
}

/** Owns the overlay window. All methods must be called on the main thread. */
class OverlayController(private val appContext: Context) {

    private var view: BlurOverlayView? = null
    private var windowManager: WindowManager? = null
    private var params: LP? = null
    var mode: OverlayMode = OverlayMode.NONE
        private set

    fun attach(display: Display, width: Int, height: Int): OverlayMode {
        detach()
        val a11y = BlurAccessibilityService.instance.value
        val (ctx, type, alpha) = when {
            a11y != null -> Triple(a11y, LP.TYPE_ACCESSIBILITY_OVERLAY, 1f)
            Settings.canDrawOverlays(appContext) -> Triple(
                // The one-step createWindowContext(display, ...) needs Android 12; this also works on 11.
                appContext.createDisplayContext(display).createWindowContext(LP.TYPE_APPLICATION_OVERLAY, null),
                LP.TYPE_APPLICATION_OVERLAY,
                maxPassThroughOpacity(),
            )
            else -> {
                mode = OverlayMode.NONE
                return mode
            }
        }
        val wm = ctx.getSystemService(WindowManager::class.java)
        val p = LP(
            width, height, type,
            LP.FLAG_NOT_TOUCHABLE or LP.FLAG_NOT_FOCUSABLE or LP.FLAG_LAYOUT_IN_SCREEN or
                LP.FLAG_LAYOUT_NO_LIMITS or LP.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            this.alpha = alpha
            layoutInDisplayCutoutMode = LP.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            title = "HalalBlur overlay"
        }
        val v = BlurOverlayView(ctx)
        try {
            wm.addView(v, p)
        } catch (e: RuntimeException) {
            // The permission or accessibility token can disappear between the check and this call.
            Log.e("OverlayController", "Could not add the overlay window", e)
            return OverlayMode.NONE
        }
        view = v
        windowManager = wm
        params = p
        mode = if (type == LP.TYPE_ACCESSIBILITY_OVERLAY) OverlayMode.ACCESSIBILITY else OverlayMode.APP
        return mode
    }

    fun resize(width: Int, height: Int) {
        val p = params ?: return
        if (p.width == width && p.height == height) return
        p.width = width
        p.height = height
        runCatching { windowManager?.updateViewLayout(view, p) }
    }

    fun render(state: RenderState) {
        view?.setState(state)
    }

    fun detach() {
        val v = view ?: return
        runCatching { windowManager?.removeViewImmediate(v) }
        view = null
        windowManager = null
        params = null
        mode = OverlayMode.NONE
    }

    private fun maxPassThroughOpacity(): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 1f
        val im = appContext.getSystemService(InputManager::class.java)
        return im.maximumObscuringOpacityForTouch.coerceIn(0f, 1f)
    }
}
