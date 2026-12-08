package com.halalblur.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.halalblur.app.capture.PipelineStatus
import com.halalblur.app.overlay.BlurAccessibilityService
import com.halalblur.app.overlay.OverlayMode
import com.halalblur.app.settings.BlurShape
import com.halalblur.app.settings.BlurStyle
import com.halalblur.app.settings.BlurTarget
import com.halalblur.app.settings.NsfwMode
import com.halalblur.app.settings.Performance
import com.halalblur.app.settings.Settings
import com.halalblur.app.settings.SettingsStore
import com.halalblur.app.settings.Strictness
import com.halalblur.app.settings.ThemeMode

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

    val canOverlay = remember(resumeTick) { AndroidSettings.canDrawOverlays(context) }
    val notificationsOk = remember(resumeTick) {
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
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

private data class SetupState(val overlay: Boolean, val fullStrength: Boolean, val notifications: Boolean)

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
private fun PageTitle(title: String, subtitle: String) {
    Text(title, style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(4.dp))
    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---- Home ----

@Composable
private fun ColumnScope.HomeTab(settings: Settings, status: PipelineStatus, setup: SetupState, notice: String?, actions: HomeActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("HalalBlur", style = MaterialTheme.typography.headlineMedium)
            Text("Blurs people on screen, in any app", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OnDeviceChip()
    }

    Spacer(Modifier.height(20.dp))
    PowerCard(settings, status, fullStrength = status.overlayMode == OverlayMode.ACCESSIBILITY || (!status.running && setup.fullStrength)) {
        if (status.running) actions.stop() else actions.start()
    }

    val message = notice ?: status.error
    AnimatedVisibility(message != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Banner(BannerKind.ERROR, message.orEmpty(), Icons.Rounded.Warning, Modifier.padding(top = 12.dp))
    }
    AnimatedVisibility(status.running && status.overlayMode == OverlayMode.APP, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Banner(
            BannerKind.WARNING,
            title = "Blur is 80% opaque",
            text = "Android limits ordinary overlays, so people can stay faintly visible. Turn on the accessibility overlay for a fully opaque blur.",
            icon = Icons.Rounded.Warning,
            action = "Turn on full strength",
            onAction = actions.openAccessibilitySettings,
            modifier = Modifier.padding(top = 12.dp),
        )
    }

    AnimatedVisibility(!(setup.overlay && setup.fullStrength && setup.notifications)) {
        Column {
            Spacer(Modifier.height(28.dp))
            SetupCard(setup, actions)
        }
    }

    Spacer(Modifier.height(28.dp))
    SectionLabel("Who to blur")
    SegmentedControl(BlurTarget.entries, settings.target, { t -> SettingsStore.update { it.copy(target = t) } }, { it.label })
    AnimatedVisibility(settings.target != BlurTarget.EVERYONE, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        AppCard(Modifier.padding(top = 12.dp), padding = false) {
            SwitchRow(
                title = "Blur when unsure",
                body = "People whose face has not been seen yet stay blurred until the app is confident.",
                checked = settings.blurUncertain,
                onChange = { v -> SettingsStore.update { it.copy(blurUncertain = v) } },
            )
        }
    }

    Spacer(Modifier.height(28.dp))
    SectionLabel("Explicit content")
    SegmentedControl(NsfwMode.entries, settings.nsfw, { m -> SettingsStore.update { it.copy(nsfw = m) } }, { it.label })
    Spacer(Modifier.height(10.dp))
    Hint(
        when (settings.nsfw) {
            NsfwMode.OFF -> "Explicit content is not checked separately."
            NsfwMode.STANDARD -> "Always blurs anyone showing exposed intimate parts, whatever the setting above."
            NsfwMode.STRICT -> "Also blurs covered intimate areas, exposed bellies and bare chests. Blurs more by mistake."
        },
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
}

@Composable
private fun OnDeviceChip() {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier
            .clip(CircleShape)
            .border(1.dp, c.outline, CircleShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Lock, contentDescription = null, tint = c.primary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text("On device", style = MaterialTheme.typography.labelMedium.copy(letterSpacing = MaterialTheme.typography.labelSmall.letterSpacing), color = c.onSurfaceVariant)
    }
}

@Composable
private fun PowerCard(settings: Settings, status: PipelineStatus, fullStrength: Boolean, onToggle: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val running = status.running
    Surface(
        shape = MaterialTheme.shapes.large,
        color = c.surface,
        border = BorderStroke(1.dp, c.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            PowerButton(running, onToggle)
            Spacer(Modifier.height(20.dp))
            AnimatedContent(running, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }, label = "powerText") { on ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (on) "Blurring is on" else "Blurring is off", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (on) {
                            "${settings.target.label} · ${settings.strictness.label} · ${if (fullStrength) "Full strength" else "80% opacity"}"
                        } else {
                            "Android will ask to share your screen. Choose Entire screen; nothing is recorded."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            AnimatedVisibility(running, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Column {
                    Spacer(Modifier.height(20.dp))
                    HorizontalDivider(color = c.outline)
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        LiveStat("${status.people}", "on screen", Modifier.weight(1f))
                        VerticalDivider(color = c.outline)
                        LiveStat("${status.blurred}", "blurred", Modifier.weight(1f))
                        VerticalDivider(color = c.outline)
                        LiveStat("%.1f".format(status.fps), "checks / s", Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveStat(value: String, label: String, modifier: Modifier) {
    Column(modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The start/stop control. While running, an arc circles the button: it shows the screen is being
 * checked, and stops the moment blurring does.
 */
@Composable
private fun PowerButton(running: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, label = "pressScale")
    val container by animateColorAsState(if (running) c.primary else c.primaryContainer, tween(300), label = "powerBg")
    val content by animateColorAsState(if (running) c.onPrimary else c.onPrimaryContainer, tween(300), label = "powerFg")

    Box(Modifier.size(160.dp), contentAlignment = Alignment.Center) {
        if (running) ScanRing(160.dp) else Canvas(Modifier.size(160.dp)) {
            drawCircle(c.outline, style = Stroke(1.5.dp.toPx()))
        }
        Box(
            Modifier
                .size(128.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(CircleShape)
                .background(container)
                .clickable(
                    interactionSource = interaction,
                    indication = ripple(color = content),
                    role = Role.Button,
                    onClickLabel = if (running) "Stop blurring" else "Start blurring",
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PowerGlyph(content, 34.dp)
                Spacer(Modifier.height(8.dp))
                Text(if (running) "Stop" else "Start", style = MaterialTheme.typography.titleMedium, color = content)
            }
        }
    }
}

@Composable
private fun ScanRing(size: Dp) {
    val c = MaterialTheme.colorScheme
    val spin = rememberInfiniteTransition(label = "scan")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    Canvas(Modifier.size(size)) {
        val stroke = 3.dp.toPx()
        drawCircle(c.primary.copy(alpha = 0.16f), radius = this.size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
        rotate(angle) {
            drawArc(
                c.primary,
                startAngle = -90f,
                sweepAngle = 72f,
                useCenter = false,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
private fun PowerGlyph(color: androidx.compose.ui.graphics.Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = 2.6.dp.toPx()
        val r = this.size.minDimension / 2 - w
        val center = Offset(this.size.width / 2, this.size.height / 2 + w * 0.3f)
        drawArc(
            color, startAngle = -60f, sweepAngle = 300f, useCenter = false,
            topLeft = Offset(center.x - r, center.y - r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
            style = Stroke(w, cap = StrokeCap.Round),
        )
        drawLine(color, Offset(center.x, w / 2), Offset(center.x, center.y - r * 0.15f), w, StrokeCap.Round)
    }
}

@Composable
private fun SetupCard(setup: SetupState, actions: HomeActions) {
    val c = MaterialTheme.colorScheme
    val showNotifications = Build.VERSION.SDK_INT >= 33
    val total = if (showNotifications) 3 else 2
    val done = listOf(setup.overlay, setup.fullStrength, showNotifications && setup.notifications).count { it }
    val progress by animateFloatAsState(done / total.toFloat(), tween(400), label = "setupProgress")

    AppCard(padding = false) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Finish setup", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text("$done of $total", style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                color = c.primary,
                trackColor = c.surfaceContainerHighest,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
        }
        SetupRow(
            number = 1,
            title = "Display over other apps",
            body = "Required to draw the blur on top of other apps.",
            done = setup.overlay,
            action = "Allow",
            onAction = actions.openOverlaySettings,
        )
        SetupRow(
            number = 2,
            title = "Full-strength blur",
            body = "Turn on HalalBlur in Accessibility so the blur is fully opaque. It only draws; it reads nothing. " +
                "If the switch is greyed out, open App info, tap the menu, then \"Allow restricted settings\".",
            done = setup.fullStrength,
            action = "Open Accessibility",
            onAction = actions.openAccessibilitySettings,
            secondaryAction = "App info",
            onSecondary = actions.openAppInfo,
        )
        if (showNotifications) {
            SetupRow(
                number = 3,
                title = "Notifications",
                body = "Shows a Stop button in your notifications while blurring.",
                done = setup.notifications,
                action = "Allow",
                onAction = actions.requestNotifications,
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun SetupRow(
    number: Int,
    title: String,
    body: String,
    done: Boolean,
    action: String,
    onAction: () -> Unit,
    secondaryAction: String? = null,
    onSecondary: () -> Unit = {},
) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
        StepMark(done, number)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(top = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (done) c.onSurfaceVariant else c.onSurface)
            if (!done) {
                Spacer(Modifier.height(3.dp))
                Text(body, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onAction, shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, c.primary.copy(alpha = 0.5f))) {
                        Text(action)
                    }
                    if (secondaryAction != null) {
                        OutlinedButton(onClick = onSecondary, shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, c.outline)) {
                            Text(secondaryAction, color = c.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

// ---- Adjust ----

@Composable
private fun ColumnScope.AdjustTab(settings: Settings) {
    PageTitle("Adjust", "How the blur looks, and how hard HalalBlur looks for people.")

    Spacer(Modifier.height(24.dp))
    SectionLabel("Appearance")
    AppCard {
        BlurPreview(settings.style, settings.shape, settings.blurStrength)
        Spacer(Modifier.height(16.dp))
        SegmentedControl(BlurStyle.entries, settings.style, { s -> SettingsStore.update { it.copy(style = s) } }, { it.label })
        AnimatedVisibility(settings.style != BlurStyle.SOLID, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column {
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text("Strength", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(
                        when {
                            settings.blurStrength < 0.34f -> "Light"
                            settings.blurStrength < 0.67f -> "Medium"
                            else -> "Heavy"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = settings.blurStrength,
                    onValueChange = { v -> SettingsStore.update { it.copy(blurStrength = v) } },
                    valueRange = 0f..1f,
                )
                Hint("Even the lightest setting hides faces. Heavier blur also hides body shape and colours.")
            }
        }
        Spacer(Modifier.height(20.dp))
        Text("Shape", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 4.dp))
        Spacer(Modifier.height(10.dp))
        SegmentedControl(BlurShape.entries, settings.shape, { sh -> SettingsStore.update { it.copy(shape = sh) } }, { it.label })
        Spacer(Modifier.height(10.dp))
        Hint(
            when (settings.shape) {
                BlurShape.OUTLINE -> "Follows the person's body, so text and background around them stay visible. Falls back to a box when the outline is unclear."
                BlurShape.BOX -> "Covers a rectangle around each person. Fastest, and hides the body shape too."
            },
        )
    }

    Spacer(Modifier.height(28.dp))
    SectionLabel("Strictness")
    ChoiceList(
        Strictness.entries, settings.strictness, { st -> SettingsStore.update { it.copy(strictness = st) } },
        title = { it.label },
        body = {
            when (it) {
                Strictness.RELAXED -> "Leaves someone unblurred once 88% sure they are not who you chose, and only blurs clear detections. Fewest mistaken blurs."
                Strictness.BALANCED -> "Leaves someone unblurred only when 95% sure."
                Strictness.STRICT -> "Leaves someone unblurred only when 98% sure, and blurs less certain detections too. Safest, but blurs more people by mistake."
            }
        },
        tag = { if (it == Strictness.BALANCED) "Recommended" else null },
    )

    Spacer(Modifier.height(28.dp))
    SectionLabel("Performance")
    ChoiceList(
        Performance.entries, settings.performance, { p -> SettingsStore.update { it.copy(performance = p) } },
        title = { it.label },
        body = {
            when (it) {
                Performance.BATTERY -> "Up to 4 checks a second, whole screen only. Misses more small people."
                Performance.BALANCED -> "As fast as the phone allows, and scans one section of the screen per check, so small and partly visible people are found within a few checks."
                Performance.MAXIMUM -> "Higher resolution and every screen section on every check. Finds the most people, but is slower and uses the most battery."
            }
        },
        tag = { if (it == Performance.BALANCED) "Recommended" else null },
    )

    Spacer(Modifier.height(28.dp))
    SectionLabel("App theme")
    SegmentedControl(ThemeMode.entries, settings.theme, { t -> SettingsStore.update { it.copy(theme = t) } }, { it.label })

    Spacer(Modifier.height(28.dp))
    SectionLabel("Diagnostics")
    AppCard(padding = false) {
        SwitchRow(
            title = "Show detection boxes",
            body = "Outlines every tracked person with their predicted gender. Red is blurred, green is not.",
            checked = settings.showDebug,
            onChange = { v -> SettingsStore.update { it.copy(showDebug = v) } },
        )
    }
}

// ---- About ----

@Composable
private fun ColumnScope.AboutTab(status: PipelineStatus, actions: HomeActions) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    }

    PageTitle("About", "What HalalBlur does with your screen, and what runs it.")

    Spacer(Modifier.height(24.dp))
    AppCard {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(40.dp).background(c.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Lock, contentDescription = null, tint = c.onPrimaryContainer, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Nothing leaves this phone", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "HalalBlur has no internet permission. Each frame is analysed on this device as it is shown, then discarded. Nothing is saved or recorded.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
            }
        }
    }

    Spacer(Modifier.height(28.dp))
    SectionLabel("Live diagnostics")
    AppCard {
        if (status.running) {
            StatLine("Analysed frames / s", "%.1f".format(status.fps))
            StatLine("Body detector (${if (status.bodyOnGpu) "GPU" else "CPU"})", "%.0f ms".format(status.personMs))
            StatLine("Faces + gender (parallel)", "%.0f ms".format(status.faceMs))
            StatLine("Body outlines", "%.0f ms".format(status.segmentMs))
            StatLine("People / faces", "${status.people} / ${status.faces}")
            StatLine("Blurred now", "${status.blurred}")
            StatLine("Analysis grid", status.frameSize)
            StatLine(
                "Overlay",
                when (status.overlayMode) {
                    OverlayMode.ACCESSIBILITY -> "Full strength"
                    OverlayMode.APP -> "80% opacity"
                    else -> "None"
                },
            )
        } else {
            Text("Start blurring to see live timings for each model.", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
    }

    Spacer(Modifier.height(28.dp))
    SectionLabel("Models")
    AppCard {
        ModelLine("Person detector", "EfficientDet-Lite, MediaPipe")
        ModelLine("Face detector", "SCRFD-500M, InsightFace")
        ModelLine("Gender classifier", "GenderAge, InsightFace")
        ModelLine("Body outline", "Selfie segmenter, MediaPipe")
        ModelLine("Explicit content", "NudeNet")
        Spacer(Modifier.height(10.dp))
        Text(
            "Predictions can be wrong, so keep \"Blur when unsure\" on for the safest result.",
            style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant,
        )
    }

    Spacer(Modifier.height(28.dp))
    SectionLabel("App")
    AppCard(padding = false) {
        NavRow(Icons.Rounded.Refresh, "Run setup again", "Choices and permissions, step by step", actions.runSetupAgain)
        HorizontalDivider(color = c.outline)
        NavRow(Icons.Rounded.Settings, "App info", "Android permissions and restricted settings", actions.openAppInfo)
    }

    if (version != null) {
        Spacer(Modifier.height(24.dp))
        Text(
            "HalalBlur $version",
            style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ModelLine(role: String, name: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(role, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
