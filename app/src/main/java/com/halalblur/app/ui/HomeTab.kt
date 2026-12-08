package com.halalblur.app.ui

import android.os.Build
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.halalblur.app.capture.PipelineStatus
import com.halalblur.app.overlay.OverlayMode
import com.halalblur.app.settings.NsfwMode
import com.halalblur.app.settings.Settings

@Composable
internal fun ColumnScope.HomeTab(settings: Settings, status: PipelineStatus, setup: SetupState, notice: String?, actions: HomeActions) {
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
    BlurTargetPicker(
        settings.target, settings.blurUncertain,
        unsureBody = "People whose face has not been seen yet stay blurred until the app is confident.",
    )

    Spacer(Modifier.height(28.dp))
    SectionLabel("Explicit content")
    NsfwPicker(
        settings.nsfw,
        hint = when (settings.nsfw) {
            NsfwMode.OFF -> "Explicit content is not checked separately."
            NsfwMode.STANDARD -> "Always blurs anyone showing exposed intimate parts, whatever the setting above."
            NsfwMode.STRICT -> "Also blurs covered intimate areas, exposed bellies and bare chests. Blurs more by mistake."
        },
    )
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
