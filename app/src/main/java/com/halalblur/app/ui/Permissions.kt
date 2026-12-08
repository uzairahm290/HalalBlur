package com.halalblur.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/** Notifications need asking for only from Android 13. */
fun notificationsAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

// Permissions are granted in system screens, so each check is repeated when [resumeTick] changes.

@Composable
internal fun rememberOverlayAllowed(resumeTick: Int): Boolean {
    val context = LocalContext.current
    return remember(resumeTick) { AndroidSettings.canDrawOverlays(context) }
}

@Composable
internal fun rememberNotificationsAllowed(resumeTick: Int): Boolean {
    val context = LocalContext.current
    return remember(resumeTick) { notificationsAllowed(context) }
}
