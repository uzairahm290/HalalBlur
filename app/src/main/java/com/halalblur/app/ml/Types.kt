package com.halalblur.app.ml

import kotlin.math.max
import kotlin.math.min

/** Axis-aligned box in frame pixels. Plain Kotlin so the pipeline can be unit-tested on the JVM. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val cx get() = (left + right) / 2f
    val cy get() = (top + bottom) / 2f
    val area get() = max(0f, width) * max(0f, height)

    fun iou(o: Box): Float {
        val iw = min(right, o.right) - max(left, o.left)
        val ih = min(bottom, o.bottom) - max(top, o.top)
        if (iw <= 0f || ih <= 0f) return 0f
        val inter = iw * ih
        return inter / (area + o.area - inter)
    }

    fun union(o: Box) = Box(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))
    fun offset(dx: Float, dy: Float) = Box(left + dx, top + dy, right + dx, bottom + dy)
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
    fun clip(w: Float, h: Float) = Box(left.coerceIn(0f, w), top.coerceIn(0f, h), right.coerceIn(0f, w), bottom.coerceIn(0f, h))
    fun lerp(o: Box, t: Float) = Box(
        left + (o.left - left) * t, top + (o.top - top) * t,
        right + (o.right - right) * t, bottom + (o.bottom - bottom) * t,
    )
}

/** A screen frame as packed ARGB pixels, already reduced to the analysis grid. */
class Frame(val width: Int, val height: Int, val pixels: IntArray, val timeNanos: Long)

class Face(
    val box: Box,
    val score: Float,
    /** log-odds that the face is male (positive = male, negative = female); null when not classified. */
    val maleLogit: Float?,
)

class PersonDetection(val box: Box, val score: Float)

enum class Gender { FEMALE, MALE, UNKNOWN }

/** Greedy non-maximum suppression; returns indices of kept boxes, best first. */
internal fun nms(boxes: List<Box>, scores: FloatArray, iouThreshold: Float): List<Int> {
    val order = scores.indices.sortedByDescending { scores[it] }
    val kept = ArrayList<Int>()
    for (i in order) {
        if (kept.none { boxes[it].iou(boxes[i]) > iouThreshold }) kept += i
    }
    return kept
}

/**
 * Tiled detection reports a person cut by a tile edge as a partial box inside the full one.
 * Boxes that lie mostly inside another are merged into their union, so one person gives one subject.
 */
internal fun mergeContained(dets: List<PersonDetection>, containment: Float = 0.5f): List<PersonDetection> {
    val boxes = dets.sortedByDescending { it.box.area }.map { it.box to it.score }.toMutableList()
    var i = 0
    while (i < boxes.size) {
        var j = i + 1
        while (j < boxes.size) {
            val (a, sa) = boxes[i]
            val (b, sb) = boxes[j]
            val iw = min(a.right, b.right) - max(a.left, b.left)
            val ih = min(a.bottom, b.bottom) - max(a.top, b.top)
            val inter = if (iw > 0 && ih > 0) iw * ih else 0f
            if (inter >= containment * min(a.area, b.area)) {
                boxes[i] = a.union(b) to max(sa, sb)
                boxes.removeAt(j)
                j = i + 1
            } else {
                j++
            }
        }
        i++
    }
    return boxes.map { PersonDetection(it.first, it.second) }
}
