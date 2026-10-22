package com.halalblur.app.ui

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.halalblur.app.settings.BlurShape
import com.halalblur.app.settings.BlurStyle

/**
 * A small scene (a person by a window, with a caption beside them) and the chosen blur applied over
 * it, so style, shape and strength can be judged before starting. Every measure is a fraction of the
 * canvas height so the mask shapes and the drawing always agree.
 */
private class Scene(val w: Float, val h: Float) {
    val cx = w * 0.62f
    val head = Offset(cx, h * 0.36f)
    val headR = h * 0.12f
    val body = RoundRect(Rect(cx - h * 0.24f, h * 0.53f, cx + h * 0.24f, h * 1.1f), CornerRadius(h * 0.16f))
    val hair = Rect(cx - headR * 1.08f, head.y - headR * 1.12f, cx + headR * 1.08f, head.y + headR * 0.2f)
    val window = Rect(w * 0.06f, h * 0.1f, w * 0.34f, h * 0.56f)
    val floorY = h * 0.84f

    /** Caption bars to the left (outside both masks) and a handle near the shoulder (inside the box only). */
    val captions = listOf(
        Rect(w * 0.06f, h * 0.66f, w * 0.38f, h * 0.70f),
        Rect(w * 0.06f, h * 0.74f, w * 0.30f, h * 0.78f),
    )
    val handle = Rect(cx + h * 0.14f, h * 0.24f, cx + h * 0.30f, h * 0.28f)

    val box = Rect(cx - h * 0.30f, h * 0.18f, cx + h * 0.30f, h)

    fun colorAt(x: Float, y: Float, s: SceneColors): Color {
        val dx = x - head.x
        val dy = y - head.y
        return when {
            dx * dx + dy * dy <= headR * headR -> if (hair.contains(Offset(x, y)) && y < head.y - headR * 0.25f) s.hair else s.skin
            x in body.left..body.right && y >= body.top -> s.garment
            captions.any { it.contains(Offset(x, y)) } || handle.contains(Offset(x, y)) -> s.text
            y >= floorY -> s.floor
            window.contains(Offset(x, y)) -> s.window
            else -> s.wall
        }
    }
}

private fun DrawScope.drawScene(s: SceneColors) {
    val g = Scene(size.width, size.height)
    drawRect(s.wall)
    drawRoundRect(s.window, g.window.topLeft, g.window.size, CornerRadius(6.dp.toPx()))
    drawRect(s.floor, Offset(0f, g.floorY), Size(size.width, size.height - g.floorY))
    g.captions.forEach { drawRoundRect(s.text, it.topLeft, it.size, CornerRadius(it.height / 2)) }
    drawRoundRect(s.text, g.handle.topLeft, g.handle.size, CornerRadius(g.handle.height / 2))
    drawRoundRect(s.garment, Offset(g.body.left, g.body.top), Size(g.body.width, g.body.height), CornerRadius(g.body.topLeftCornerRadius.x))
    drawCircle(s.skin, g.headR, g.head)
    drawArc(s.hair, 180f, 180f, true, Offset(g.head.x - g.headR * 1.04f, g.head.y - g.headR * 1.1f), Size(g.headR * 2.08f, g.headR * 1.7f))
}

private val OutlineMask = GenericShape { size, _ ->
    val g = Scene(size.width, size.height)
    val pad = size.height * 0.03f
    addOval(Rect(g.head.x - g.headR - pad, g.head.y - g.headR - pad, g.head.x + g.headR + pad, g.head.y + g.headR + pad))
    addRoundRect(
        RoundRect(
            Rect(g.body.left - pad, g.body.top - pad, g.body.right + pad, g.body.bottom),
            CornerRadius(g.body.topLeftCornerRadius.x + pad),
        ),
    )
}

private val BoxMask = GenericShape { size, _ -> addRect(Scene(size.width, size.height).box) }

@Composable
fun BlurPreview(style: BlurStyle, shape: BlurShape, strength: Float, modifier: Modifier = Modifier) {
    val scene = LocalSceneColors.current
    val mask: Shape = if (shape == BlurShape.OUTLINE) OutlineMask else BoxMask
    // Real blur needs RenderEffect (Android 12+). Older phones get the mosaic, which reads the same in a thumbnail.
    val canBlur = Build.VERSION.SDK_INT >= 31
    val description = remember(style, shape) { "Preview: ${style.label.lowercase()} over the ${shape.label.lowercase()}" }

    Box(
        modifier
            .fillMaxWidth()
            .height(196.dp)
            .clip(MaterialTheme.shapes.medium)
            .semantics { contentDescription = description },
    ) {
        Canvas(Modifier.fillMaxSize()) { drawScene(scene) }
        Box(Modifier.fillMaxSize().clip(mask)) {
            when {
                style == BlurStyle.SOLID -> Box(Modifier.fillMaxSize().background(scene.solid))
                style == BlurStyle.BLUR && canBlur -> Canvas(
                    Modifier
                        .fillMaxSize()
                        .blur(lerp(14f, 44f, strength).dp, BlurredEdgeTreatment.Unbounded),
                ) { drawScene(scene) }
                else -> Canvas(Modifier.fillMaxSize()) {
                    val g = Scene(size.width, size.height)
                    val tile = lerp(7f, 18f, if (style == BlurStyle.BLUR) 0.4f else strength).dp.toPx()
                    var y = g.box.top
                    while (y < size.height) {
                        var x = g.box.left
                        while (x < g.box.right) {
                            drawRect(g.colorAt(x + tile / 2, y + tile / 2, scene), Offset(x, y), Size(tile + 0.5f, tile + 0.5f))
                            x += tile
                        }
                        y += tile
                    }
                }
            }
        }
    }
}
