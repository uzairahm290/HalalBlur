package com.halalblur.app.ui

import android.provider.Settings as AndroidSettings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.halalblur.app.capture.PipelineStatus
import com.halalblur.app.overlay.BlurAccessibilityService
import com.halalblur.app.settings.Settings
import com.halalblur.app.settings.SettingsStore

class HomeActions(
    val start: () -> Unit,
    val stop: () -> Unit,
    val openOverlaySettings: () -> Unit,
    val openAccessibilitySettings: () -> Unit,
    val openAppInfo: () -> Unit,
    val requestNotifications: () -> Unit,
    val runSetupAgain: () -> Unit = {},
)

private enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    ADJUST("Adjust", Icons.Rounded.Settings),
    ABOUT("About", Icons.Rounded.Info),
}

@Composable
fun HomeScreen(resumeTick: Int, notice: String?, actions: HomeActions) {
    val settings by SettingsStore.state.collectAsStateWithLifecycle()
    val status by PipelineStatus.state.collectAsStateWithLifecycle()
    val a11y by BlurAccessibilityService.instance.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val canOverlay = rememberOverlayAllowed(resumeTick)
    val notificationsOk = rememberNotificationsAllowed(resumeTick)
    // The service connects a moment after launch; the system setting is known at once, so the setup
    // card does not flash in and out on a cold start.
    val a11yEnabled = remember(resumeTick) {
        AndroidSettings.Secure.getString(context.contentResolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().contains("${context.packageName}/", ignoreCase = true)
    }
    val fullStrength = a11y != null || a11yEnabled
    val setup = SetupState(overlay = canOverlay || fullStrength, fullStrength = fullStrength, notifications = notificationsOk)

    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = Tab.entries[tabIndex]
    // One scroll state per tab, so switching tabs keeps each one where it was.
    val scrolls = Tab.entries.map { rememberScrollState() }
    BackHandler(enabled = tab != Tab.HOME) { tabIndex = Tab.HOME.ordinal }

    val c = MaterialTheme.colorScheme
    Scaffold(
        containerColor = c.background,
        bottomBar = {
            Column {
                HorizontalDivider(color = c.outline)
                NavigationBar(containerColor = c.surface, tonalElevation = 0.dp) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = t == tab,
                            onClick = { tabIndex = t.ordinal },
                            icon = { Icon(t.icon, contentDescription = null) },
                            label = { Text(t.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = c.onPrimaryContainer,
                                selectedTextColor = c.onSurface,
                                indicatorColor = c.primaryContainer,
                                unselectedIconColor = c.onSurfaceVariant,
                                unselectedTextColor = c.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
        },
    ) { inner ->
        AnimatedContent(
            targetState = tab,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            modifier = Modifier.padding(inner),
            label = "tab",
        ) { t ->
            TabPage(scrolls[t.ordinal]) {
                when (t) {
                    Tab.HOME -> HomeTab(settings, status, setup, notice, actions)
                    Tab.ADJUST -> AdjustTab(settings)
                    Tab.ABOUT -> AboutTab(status, actions)
                }
            }
        }
    }
}

internal data class SetupState(val overlay: Boolean, val fullStrength: Boolean, val notifications: Boolean)

@Composable
private fun TabPage(scroll: ScrollState, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 20.dp)
            .padding(top = 20.dp, bottom = 32.dp),
        content = content,
    )
}

@Composable
internal fun PageTitle(title: String, subtitle: String) {
    Text(title, style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(4.dp))
    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
