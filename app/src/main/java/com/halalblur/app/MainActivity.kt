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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
    private var showA11yDisclosure by mutableStateOf(false)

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
                    openAccessibilitySettings = { showA11yDisclosure = true },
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
                if (showA11yDisclosure) {
                    AlertDialog(
                        onDismissRequest = { showA11yDisclosure = false },
                        title = { Text("Accessibility Service Disclosure") },
                        text = {
                            Text(
                                "HalalBlur uses Android's AccessibilityService API solely to display a fully opaque (100%) blur overlay on top of other apps while letting your taps pass through normally.\n\n" +
                                    "This service does not read your screen content, text, passwords, messages, or actions. HalalBlur has no internet permission, so no personal or sensitive data is ever collected, stored, or shared.\n\n" +
                                    "This permission is optional and you can turn it off anytime in Android Settings.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showA11yDisclosure = false
                                    startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
                                },
                            ) {
                                Text("Agree & open settings")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showA11yDisclosure = false }) {
                                Text("Not now")
                            }
                        },
                    )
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
