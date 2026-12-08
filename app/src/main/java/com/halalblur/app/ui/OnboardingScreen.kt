package com.halalblur.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.halalblur.app.overlay.BlurAccessibilityService
import com.halalblur.app.settings.BlurTarget
import com.halalblur.app.settings.NsfwMode
import com.halalblur.app.settings.SettingsStore

private enum class Step { WELCOME, CHOICES, OVERLAY, ACCESSIBILITY, NOTIFICATIONS, READY }

/**
 * First-run setup: explains the app, collects the user's choices, and walks through each permission
 * with a live status. [onFinish] receives true when the user chose to start blurring right away.
 */
@Composable
fun OnboardingScreen(resumeTick: Int, actions: HomeActions, onFinish: (startNow: Boolean) -> Unit) {
    val steps = remember {
        Step.entries.filter { it != Step.NOTIFICATIONS || Build.VERSION.SDK_INT >= 33 }
    }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val step = steps[index]
    val context = LocalContext.current
    val settings by SettingsStore.state.collectAsStateWithLifecycle()
    val a11y by BlurAccessibilityService.instance.collectAsStateWithLifecycle()
    val canOverlay = remember(resumeTick) { AndroidSettings.canDrawOverlays(context) }
    val notificationsOk = remember(resumeTick) {
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val overlayReady = canOverlay || a11y != null
    val next = { if (index < steps.lastIndex) index++ }

    BackHandler(enabled = index > 0) { index-- }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
            // Progress and skip
            Row(verticalAlignment = Alignment.CenterVertically) {
                StepBar(index, steps.size, Modifier.weight(1f))
                Spacer(Modifier.width(16.dp))
                if (step != Step.READY) {
                    TextButton(onClick = { onFinish(false) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text("Skip setup")
                    }
                } else {
                    Spacer(Modifier.height(40.dp))
                }
            }

            AnimatedContent(
                targetState = index,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(tween(260)) { it / 6 * dir } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(200)) { -it / 6 * dir } + fadeOut(tween(200)))
                },
                modifier = Modifier.weight(1f),
                label = "onboarding",
            ) { i ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 24.dp, bottom = 16.dp),
                ) {
                    when (steps[i]) {
                        Step.WELCOME -> Welcome()
                        Step.CHOICES -> Choices(settings.target, settings.blurUncertain, settings.nsfw)
                        Step.OVERLAY -> OverlayStep(overlayReady)
                        Step.ACCESSIBILITY -> AccessibilityStep(a11y != null, actions)
                        Step.NOTIFICATIONS -> NotificationStep(notificationsOk)
                        Step.READY -> Ready(settings.target, settings.blurUncertain, settings.nsfw, a11y != null)
                    }
                }
            }

            // Bottom actions
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (index > 0) {
                    TextButton(onClick = { index-- }) { Text("Back") }
                }
                Spacer(Modifier.weight(1f))
                when (step) {
                    Step.WELCOME -> Primary("Get started", next)
                    Step.CHOICES -> Primary("Continue", next)
                    Step.OVERLAY ->
                        if (overlayReady) Primary("Continue", next) else Primary("Open settings", actions.openOverlaySettings)
                    Step.ACCESSIBILITY ->
                        if (a11y != null) {
                            Primary("Continue", next)
                        } else {
                            TextButton(onClick = next) { Text("Skip for now") }
                            Spacer(Modifier.width(8.dp))
                            Primary("Open settings", actions.openAccessibilitySettings)
                        }
                    Step.NOTIFICATIONS ->
                        if (notificationsOk) {
                            Primary("Continue", next)
                        } else {
                            TextButton(onClick = next) { Text("Not now") }
                            Spacer(Modifier.width(8.dp))
                            Primary("Allow", actions.requestNotifications)
                        }
                    Step.READY -> {
                        TextButton(onClick = { onFinish(false) }) { Text("Not now") }
                        Spacer(Modifier.width(8.dp))
                        Primary("Start blurring") { onFinish(true) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Primary(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        contentPadding = PaddingValues(horizontal = 24.dp),
        modifier = Modifier.height(52.dp).widthIn(min = 132.dp),
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun StepBar(index: Int, count: Int, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { i ->
            val fill by animateFloatAsState(if (i <= index) 1f else 0f, tween(300), label = "step")
            Box(
                Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(lerp(c.outline, c.primary, fill)),
            )
        }
    }
}

@Composable
private fun Heading(kicker: String, title: String, body: String) {
    Text(kicker.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(10.dp))
    Text(title, style = MaterialTheme.typography.displaySmall)
    Spacer(Modifier.height(12.dp))
    Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Point(icon: ImageVector, title: String, body: String) {
    Row(Modifier.padding(vertical = 8.dp)) {
        Box(
            Modifier
                .size(36.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(2.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NumberedStep(n: Int, text: @Composable () -> Unit) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .size(26.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("$n", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(14.dp))
        Box(Modifier.padding(top = 3.dp)) { text() }
    }
}

@Composable
private fun StepText(plain: String, bold: String? = null, after: String = "") {
    Text(
        buildAnnotatedString {
            append(plain)
            if (bold != null) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(bold) }
            append(after)
        },
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun StatusChip(done: Boolean, doneText: String, todoText: String) {
    val c = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = if (done) c.primaryContainer else Color.Transparent,
        border = if (done) null else BorderStroke(1.dp, c.outline),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (done) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = c.primary, modifier = Modifier.size(16.dp))
            } else {
                Box(Modifier.size(8.dp).background(c.tertiary, CircleShape))
            }
            Spacer(Modifier.width(8.dp))
            Text(
                if (done) doneText else todoText,
                style = MaterialTheme.typography.labelLarge,
                color = if (done) c.onPrimaryContainer else c.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    AppCard { content() }
}

// ---- Steps ----

@Composable
private fun Welcome() {
    WelcomeArt(Modifier.fillMaxWidth().aspectRatio(1.6f))
    Spacer(Modifier.height(28.dp))
    Heading(
        "HalalBlur",
        "See only what you choose to see",
        "HalalBlur blurs people on your screen in any app, from TikTok and Instagram to YouTube and your gallery. You decide whose images are blurred.",
    )
    Spacer(Modifier.height(16.dp))
    Point(Icons.Rounded.Lock, "Stays on your phone", "HalalBlur has no internet permission. Your screen is analysed on this device and never leaves it.")
    Point(Icons.Rounded.Person, "Blurs the person, not the post", "The blur follows each person's outline, so captions and text around them stay readable.")
    Point(Icons.Rounded.Warning, "Explicit content too", "Exposed bodies are blurred whatever your other settings are.")
}

@Composable
private fun Choices(target: BlurTarget, unsure: Boolean, nsfw: NsfwMode) {
    Heading("Your choices", "Who should be blurred?", "You can change any of this later from the main screen.")
    Spacer(Modifier.height(24.dp))
    SectionLabel("Blur")
    SegmentedControl(BlurTarget.entries, target, { t -> SettingsStore.update { it.copy(target = t) } }, { it.label })
    AnimatedVisibility(target != BlurTarget.EVERYONE, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        AppCard(Modifier.padding(top = 12.dp), padding = false) {
            SwitchRow(
                title = "Blur when unsure",
                body = "Someone whose face has not been seen yet, for example from behind, stays blurred until the app is confident. Recommended.",
                checked = unsure,
                onChange = { v -> SettingsStore.update { it.copy(blurUncertain = v) } },
            )
        }
    }
    Spacer(Modifier.height(28.dp))
    SectionLabel("Explicit content")
    SegmentedControl(NsfwMode.entries, nsfw, { m -> SettingsStore.update { it.copy(nsfw = m) } }, { it.label })
    Spacer(Modifier.height(10.dp))
    Text(
        when (nsfw) {
            NsfwMode.OFF -> "Explicit content is not checked separately."
            NsfwMode.STANDARD -> "Blurs anyone showing exposed intimate parts."
            NsfwMode.STRICT -> "Also blurs covered intimate areas, bare bellies and bare chests. Blurs more by mistake."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun OverlayStep(ready: Boolean) {
    Heading(
        "Permission 1 of ${if (Build.VERSION.SDK_INT >= 33) 3 else 2}",
        "Let HalalBlur draw the blur",
        "The blur is drawn on top of whichever app you are using. Android asks you to allow this once.",
    )
    Spacer(Modifier.height(20.dp))
    StatusChip(ready, "Allowed", "Not allowed yet")
    Spacer(Modifier.height(20.dp))
    Panel {
        NumberedStep(1) { StepText("Tap ", "Open settings", ".") }
        NumberedStep(2) { StepText("Switch on ", "Allow display over other apps", " for HalalBlur.") }
        NumberedStep(3) { StepText("Come back here with the back button.") }
    }
}

@Composable
private fun AccessibilityStep(on: Boolean, actions: HomeActions) {
    Heading(
        "Permission 2 of ${if (Build.VERSION.SDK_INT >= 33) 3 else 2} · Recommended",
        "Turn on full-strength blur",
        "Without this, Android only lets the blur be 80% opaque, so people can stay faintly visible behind it.",
    )
    Spacer(Modifier.height(20.dp))
    StatusChip(on, "On", "Off")
    Spacer(Modifier.height(20.dp))
    Panel {
        NumberedStep(1) { StepText("Tap ", "Open settings", ".") }
        NumberedStep(2) { StepText("Go to ", "Installed apps", " (on some phones, Downloaded apps).") }
        NumberedStep(3) { StepText("Choose ", "HalalBlur full-strength overlay", " and switch it on.") }
    }
    Spacer(Modifier.height(16.dp))
    Text("If the switch is greyed out", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    Text(
        "Android blocks this for apps installed outside the Play Store. Open App info, tap the three-dot menu, choose \"Allow restricted settings\", then try again.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = actions.openAppInfo, shape = MaterialTheme.shapes.small) { Text("Open App info") }
    Spacer(Modifier.height(16.dp))
    Text(
        "This service only draws the blur. It does not read your screen, messages or taps.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun NotificationStep(ok: Boolean) {
    Heading(
        "Permission 3 of 3 · Optional",
        "Keep a Stop button handy",
        "While blurring is on, a notification lets you stop it from anywhere. Without it you need to open HalalBlur to stop.",
    )
    Spacer(Modifier.height(20.dp))
    StatusChip(ok, "Allowed", "Not allowed yet")
}

@Composable
private fun Ready(target: BlurTarget, unsure: Boolean, nsfw: NsfwMode, fullStrength: Boolean) {
    Heading("All set", "You're ready", "Here is how HalalBlur will work. You can change it from the main screen.")
    Spacer(Modifier.height(20.dp))
    Panel {
        SummaryLine("Blurring", target.label)
        if (target != BlurTarget.EVERYONE) SummaryLine("When unsure", if (unsure) "Blurred" else "Not blurred")
        SummaryLine("Explicit content", nsfw.label)
        SummaryLine("Blur strength", if (fullStrength) "Full" else "80% (turn on full-strength blur)")
    }
    Spacer(Modifier.height(20.dp))
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("One more step from Android", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(6.dp))
            Text(
                buildAnnotatedString {
                    append("Android will ask to share your screen. Choose ")
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("Entire screen") }
                    append(", then ")
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("Start now") }
                    append(". The screen is only analysed on this phone and is never recorded.")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun SummaryLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** A phone showing two people: one clear, one hidden behind a soft mosaic that follows their outline. */
@Composable
private fun WelcomeArt(modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    Canvas(modifier) {
        val phoneH = size.height
        val phoneW = phoneH * 0.56f
        val left = (size.width - phoneW) / 2f
        val r = phoneW * 0.12f
        drawRoundRect(c.surface, Offset(left, 0f), Size(phoneW, phoneH), CornerRadius(r, r))
        drawRoundRect(c.outline, Offset(left, 0f), Size(phoneW, phoneH), CornerRadius(r, r), style = Stroke(width = 2.dp.toPx()))

        val ink = c.onSurfaceVariant.copy(alpha = 0.55f)
        val base = phoneH * 0.86f

        // Clear person on the left.
        val lx = left + phoneW * 0.32f
        drawCircle(ink, phoneW * 0.085f, Offset(lx, phoneH * 0.38f))
        drawRoundRect(ink, Offset(lx - phoneW * 0.14f, phoneH * 0.5f), Size(phoneW * 0.28f, base - phoneH * 0.5f), CornerRadius(phoneW * 0.12f))

        // Blurred person on the right: mosaic tiles clipped to a head-and-shoulders outline.
        val rx = left + phoneW * 0.68f
        val headR = phoneW * 0.085f
        val headC = Offset(rx, phoneH * 0.38f)
        val bodyTop = phoneH * 0.5f
        val bodyL = rx - phoneW * 0.14f
        val bodyW = phoneW * 0.28f
        val tile = phoneW * 0.055f
        var y = headC.y - headR - tile
        var row = 0
        while (y < base) {
            var x = bodyL - tile
            var col = 0
            while (x < bodyL + bodyW + tile) {
                val cx = x + tile / 2
                val cy = y + tile / 2
                val inHead = (cx - headC.x) * (cx - headC.x) + (cy - headC.y) * (cy - headC.y) <= (headR + tile * 0.6f) * (headR + tile * 0.6f)
                val inBody = cx in (bodyL - tile * 0.3f)..(bodyL + bodyW + tile * 0.3f) && cy in (bodyTop - tile * 0.3f)..base
                if (inHead || inBody) {
                    val t = ((row * 3 + col * 5) % 7) / 6f
                    drawRect(lerp(c.primaryContainer, c.primary, 0.25f + 0.5f * t), Offset(x, y), Size(tile + 0.5f, tile + 0.5f))
                }
                x += tile
                col++
            }
            y += tile
            row++
        }
    }
}
