package com.halalblur.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.halalblur.app.capture.PipelineStatus
import com.halalblur.app.overlay.OverlayMode
import com.halalblur.app.settings.Settings

@Composable
internal fun ColumnScope.AboutTab(status: PipelineStatus, actions: HomeActions) {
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
