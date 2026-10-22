package com.halalblur.app.capture

import com.halalblur.app.overlay.OverlayMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update as atomicUpdate

data class PipelineStatus(
    val running: Boolean = false,
    val overlayMode: OverlayMode = OverlayMode.NONE,
    val fps: Float = 0f,
    val personMs: Float = 0f,
    val faceMs: Float = 0f,
    val segmentMs: Float = 0f,
    val bodyOnGpu: Boolean = false,
    val totalMs: Float = 0f,
    val people: Int = 0,
    val faces: Int = 0,
    val blurred: Int = 0,
    val frameSize: String = "",
    val error: String? = null,
) {
    companion object {
        private val _state = MutableStateFlow(PipelineStatus())
        val state: StateFlow<PipelineStatus> = _state.asStateFlow()
        fun update(f: (PipelineStatus) -> PipelineStatus) {
            _state.atomicUpdate(f)
        }
    }
}
