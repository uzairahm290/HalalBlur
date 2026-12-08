package com.halalblur.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.halalblur.app.settings.BlurShape
import com.halalblur.app.settings.BlurStyle
import com.halalblur.app.settings.Performance
import com.halalblur.app.settings.Settings
import com.halalblur.app.settings.SettingsStore
import com.halalblur.app.settings.Strictness
import com.halalblur.app.settings.ThemeMode

@Composable
internal fun ColumnScope.AdjustTab(settings: Settings) {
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
