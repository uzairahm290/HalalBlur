package com.halalblur.app.overlay

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Optional accessibility service used only to host the blur overlay.
 *
 * Since Android 12, ordinary app overlays let touches through only when they are at most 80% opaque,
 * which would leave people faintly visible behind the blur. Accessibility overlays are trusted
 * windows, so they can be fully opaque and still pass every touch to the app underneath.
 * The service reads no screen content and handles no events.
 */
class BlurAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        _instance.value = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (_instance.value === this) _instance.value = null
        super.onDestroy()
    }

    companion object {
        private val _instance = MutableStateFlow<BlurAccessibilityService?>(null)
        val instance: StateFlow<BlurAccessibilityService?> = _instance.asStateFlow()
    }
}
