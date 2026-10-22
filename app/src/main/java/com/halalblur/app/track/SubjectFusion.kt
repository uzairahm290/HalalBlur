package com.halalblur.app.track

import com.halalblur.app.ml.Box
import com.halalblur.app.ml.Face
import com.halalblur.app.ml.PersonDetection
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One person on screen: a body box, a face, or both. */
class Subject(
    val box: Box,
    val score: Float,
    val maleLogit: Float?,
    val face: Box?,
)

/**
 * Pairs each face with the body that contains it. A matched person is blurred as the union of the body
 * and the head; a face without a body (close-ups, crops) becomes a head-and-shoulders region; a body
 * without a visible face still becomes a subject, with unknown gender.
 */
object SubjectFusion {

    fun headRegion(face: Box): Box = Box(
        face.left - face.width * 0.45f,
        face.top - face.height * 0.65f,
        face.right + face.width * 0.45f,
        face.bottom + face.height * 0.9f,
    )

    fun fuse(persons: List<PersonDetection>, faces: List<Face>, frameW: Int, frameH: Int): List<Subject> {
        val w = frameW.toFloat()
        val h = frameH.toFloat()
        val owner = arrayOfNulls<Face>(persons.size)
        val leftovers = ArrayList<Face>()

        for (face in faces.sortedByDescending { it.box.area }) {
            var best = -1
            var bestCost = Float.MAX_VALUE
            val fx = face.box.cx
            val fy = face.box.cy
            for ((i, p) in persons.withIndex()) {
                if (owner[i] != null) continue
                val pb = p.box
                // Face centre inside the body box grown by 10%, and the face not much wider than the body.
                if (fx < pb.left - 0.1f * pb.width || fx > pb.right + 0.1f * pb.width) continue
                if (fy < pb.top - 0.1f * pb.height || fy > pb.bottom) continue
                if (face.box.width > pb.width * 1.3f) continue
                // Prefer the body whose head position (top centre) is closest to the face.
                val cost = abs(fy - (pb.top + 0.12f * pb.height)) / pb.height + abs(fx - pb.cx) / pb.width
                if (cost < bestCost) {
                    bestCost = cost
                    best = i
                }
            }
            if (best >= 0) owner[best] = face else leftovers += face
        }

        val out = ArrayList<Subject>(persons.size + leftovers.size)
        for ((i, p) in persons.withIndex()) {
            val f = owner[i]
            val box = if (f == null) p.box else p.box.union(headRegion(f.box))
            out += Subject(box.clip(w, h), maxOf(p.score, f?.score ?: 0f), f?.maleLogit, f?.box)
        }
        for (f in leftovers) {
            out += Subject(headRegion(f.box).clip(w, h), f.score, f.maleLogit, f.box)
        }
        return absorbFaceless(out)
    }

    /**
     * A body box without a face that mostly overlaps a subject with a face is the same person seen as
     * a second, partial box (common with tiled detection). Without this it would stay "unknown" and be
     * blurred even when that person's face had been classified.
     */
    internal fun absorbFaceless(subjects: List<Subject>, overlap: Float = ABSORB_OVERLAP): List<Subject> {
        val out = subjects.filter { it.face != null }.toMutableList()
        for (s in subjects) {
            if (s.face != null) continue
            var host = -1
            var best = 0f
            for ((k, hst) in out.withIndex()) {
                if (hst.face == null) continue
                val iw = min(s.box.right, hst.box.right) - max(s.box.left, hst.box.left)
                val ih = min(s.box.bottom, hst.box.bottom) - max(s.box.top, hst.box.top)
                if (iw <= 0f || ih <= 0f) continue
                val ov = iw * ih / min(s.box.area, hst.box.area).coerceAtLeast(1e-6f)
                if (ov >= overlap && ov > best) {
                    best = ov
                    host = k
                }
            }
            if (host < 0) {
                out += s
            } else {
                val hst = out[host]
                out[host] = Subject(hst.box.union(s.box), maxOf(hst.score, s.score), hst.maleLogit, hst.face)
            }
        }
        return out
    }

    const val ABSORB_OVERLAP = 0.3f
}
