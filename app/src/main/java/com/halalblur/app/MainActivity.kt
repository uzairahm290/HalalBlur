package com.halalblur.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.halalblur.app.capture.CaptureService
import com.halalblur.app.ui.HalalBlurTheme
import com.halalblur.app.ui.HomeActions
import com.halalblur.app.ui.HomeScreen
import com.halalblur.app.ui.OnboardingScreen
import com.halalblur.app.settings.SettingsStore
import com.halalblur.app.settings.ThemeMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {

    private var resumeTick by mutableIntStateOf(0)
    private var notice by mutableStateOf<String?>(null)
    private var setupRequested by mutableStateOf(false)

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) {
            notice = null
            CaptureService.start(this, r.resultCode, data)
        } else {
            notice = "Screen capture was cancelled. HalalBlur needs it to see what is on screen."
        }
    }

    private var startAfterNotificationPrompt = false

    private val notificationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        resumeTick++
        if (startAfterNotificationPrompt) {
            startAfterNotificationPrompt = false
            requestProjection()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by SettingsStore.state.collectAsStateWithLifecycle()
            val dark = when (settings.theme) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (dark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                )
            }
            HalalBlurTheme(settings.theme) {
                val actions = HomeActions(
                    start = ::onStartPressed,
                    stop = { CaptureService.stop(this) },
                    openOverlaySettings = ::openOverlaySettings,
                    openAccessibilitySettings = {
                        startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    openAppInfo = {
                        startActivity(
                            Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
                        )
                    },
                    requestNotifications = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    runSetupAgain = { setupRequested = true },
                )
                if (!settings.onboarded || setupRequested) {
                    OnboardingScreen(resumeTick, actions) { startNow ->
                        SettingsStore.update { it.copy(onboarded = true) }
                        setupRequested = false
                        if (startNow) onStartPressed()
                    }
                } else {
                    HomeScreen(resumeTick = resumeTick, notice = notice, actions = actions)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    private fun onStartPressed() {
        val a11y = com.halalblur.app.overlay.BlurAccessibilityService.instance.value != null
        if (!a11y && !AndroidSettings.canDrawOverlays(this)) {
            notice = "Allow \"Display over other apps\" first, so HalalBlur can draw the blur."
            openOverlaySettings()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // Not required, but without it the "Stop" notification is hidden. Capture starts either way.
            startAfterNotificationPrompt = true
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        requestProjection()
    }

    private fun requestProjection() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            // Whole screen only: single-app capture would miss every other app the user opens.
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        projectionLauncher.launch(intent)
    }

    private fun openOverlaySettings() {
        startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }
}
