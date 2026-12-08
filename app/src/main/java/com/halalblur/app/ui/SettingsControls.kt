package com.halalblur.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.halalblur.app.settings.BlurTarget
import com.halalblur.app.settings.NsfwMode
import com.halalblur.app.settings.SettingsStore

// Settings controls shown on both the Home tab and during setup. Each screen supplies its own wording.

@Composable
internal fun BlurTargetPicker(target: BlurTarget, blurUncertain: Boolean, unsureBody: String) {
    SegmentedControl(BlurTarget.entries, target, { t -> SettingsStore.update { it.copy(target = t) } }, { it.label })
    AnimatedVisibility(target != BlurTarget.EVERYONE, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        AppCard(Modifier.padding(top = 12.dp), padding = false) {
            SwitchRow(
                title = "Blur when unsure",
                body = unsureBody,
                checked = blurUncertain,
                onChange = { v -> SettingsStore.update { it.copy(blurUncertain = v) } },
            )
        }
    }
}

@Composable
internal fun NsfwPicker(mode: NsfwMode, hint: String) {
    SegmentedControl(NsfwMode.entries, mode, { m -> SettingsStore.update { it.copy(nsfw = m) } }, { it.label })
    Spacer(Modifier.height(10.dp))
    Hint(hint)
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
}
