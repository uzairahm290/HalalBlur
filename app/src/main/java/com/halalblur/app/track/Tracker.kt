package com.halalblur.app.track

import com.halalblur.app.ml.Box
import com.halalblur.app.ml.Gender
import kotlin.math.abs

class Track(val id: Int, var box: Box, var timeNanos: Long) {
    /** Velocity in frame pixels per second, used to predict motion between frames and during scrolling. */
    var vx = 0f
    var vy = 0f
    var score = 0f
    var missed = 0
    var hits = 1
    var lastSeenNanos = timeNanos

    /** Explicit content was found on this person; they stay blurred while tracked, whatever their gender. */
    var explicit = false

    /** Face box from the latest frame where this track was matched, if a face was seen then. */
    var face: Box? = null

    /**
     * Running average of per-frame male log-odds from the face model. An average, not a sum: the same face
     * seen in many frames repeats the same mistake, so repetition must not turn an 87% guess into certainty.
     */
    var maleScore = 0f
        private set
    var observations = 0
        private set

    /** Set by the pipeline once this person may be left unblurred; cleared again only on clear opposite evidence. */
    var cleared = false

    /** Display label only; blur decisions use [maleScore] with the strictness thresholds. */
    val gender: Gender
        get() = when {
            observations == 0 -> Gender.UNKNOWN
            maleScore >= LABEL -> Gender.MALE
            maleScore <= -LABEL -> Gender.FEMALE
            else -> Gender.UNKNOWN
        }

    val maleProbability: Float? get() = if (observations == 0) null else (1f / (1f + kotlin.math.exp(-maleScore)))

    internal fun addEvidence(logit: Float) {
        val l = logit.coerceIn(-8f, 8f)
        maleScore = if (observations == 0) l else (1 - SMOOTHING) * maleScore + SMOOTHING * l
        observations++
    }

    companion object {
        /** Weight of the newest face reading in the running average. */
        const val SMOOTHING = 0.4f
        const val LABEL = 1.0f
    }
}

/**
 * Lightweight ByteTrack-style multi-object tracker: constant-velocity prediction, then two-stage IoU
 * association (confident detections first, low-confidence ones only to keep existing tracks alive).
 * Each track keeps a running average of its gender readings, so a person whose face was seen stays
 * classified when they turn away.
 */
class Tracker(
    // New tracks need 0.45; existing tracks continue on detections down to the detector's 0.25 (ByteTrack's two
    // thresholds). Starting tracks at 0.25 found more people but tripled false blurs on screens with no people.
    var highScore: Float = 0.45f,
    private val matchIou: Float = 0.25f,
    private val lowMatchIou: Float = 0.45f,
    /** How long an unseen track survives. Raised by the pipeline when tiles are only revisited every few frames. */
    var maxMissedNanos: Long = 600_000_000L,
) {
    private val tracks = ArrayList<Track>()
    private var nextId = 1

    val active: List<Track> get() = tracks

    fun reset() {
        tracks.clear()
    }

    fun update(subjects: List<Subject>, timeNanos: Long): List<Track> {
        // 1. Predict.
        val predicted = tracks.map { t ->
            val dt = ((timeNanos - t.timeNanos) / 1e9f).coerceIn(0f, 0.3f)
            t.box.offset(t.vx * dt, t.vy * dt)
        }

        val trackUsed = BooleanArray(tracks.size)
        val subjectUsed = BooleanArray(subjects.size)

        fun associate(subjectFilter: (Subject) -> Boolean, minIou: Float) {
            val pairs = ArrayList<Triple<Float, Int, Int>>()
            for ((si, s) in subjects.withIndex()) {
                if (subjectUsed[si] || !subjectFilter(s)) continue
                for (ti in tracks.indices) {
                    if (trackUsed[ti]) continue
                    val iou = predicted[ti].iou(s.box)
                    if (iou >= minIou) pairs += Triple(iou, si, ti)
                }
            }
            pairs.sortByDescending { it.first }
            for ((_, si, ti) in pairs) {
                if (subjectUsed[si] || trackUsed[ti]) continue
                subjectUsed[si] = true
                trackUsed[ti] = true
                apply(tracks[ti], predicted[ti], subjects[si], timeNanos)
            }
        }

        associate({ it.score >= highScore }, matchIou)
        associate({ it.score < highScore }, lowMatchIou)

        // 2. Unmatched tracks coast on their prediction until they expire.
        val it = tracks.listIterator()
        var idx = 0
        while (it.hasNext()) {
            val t = it.next()
            if (!trackUsed[idx]) {
                t.missed++
                t.face = null
                t.box = predicted[idx]
                t.timeNanos = timeNanos
                // Decelerate coasting tracks so stale boxes do not drift off.
                t.vx *= 0.5f
                t.vy *= 0.5f
                if (timeNanos - t.lastSeenNanos > maxMissedNanos) it.remove()
            }
            idx++
        }

        // 3. New tracks from confident unmatched subjects.
        for ((si, s) in subjects.withIndex()) {
            if (subjectUsed[si] || s.score < highScore) continue
            val t = Track(nextId++, s.box, timeNanos)
            t.score = s.score
            t.face = s.face
            s.maleLogit?.let(t::addEvidence)
            tracks += t
        }
        return tracks
    }

    private fun apply(t: Track, predicted: Box, s: Subject, now: Long) {
        val dt = (now - t.timeNanos) / 1e9f
        if (dt > 0.005f) {
            val mvx = (s.box.cx - t.box.cx) / dt
            val mvy = (s.box.cy - t.box.cy) / dt
            t.vx = (0.4f * t.vx + 0.6f * mvx).let { if (abs(it) < 2f) 0f else it }
            t.vy = (0.4f * t.vy + 0.6f * mvy).let { if (abs(it) < 2f) 0f else it }
        }
        t.box = predicted.lerp(s.box, 0.85f)
        t.timeNanos = now
        t.lastSeenNanos = now
        t.score = s.score
        t.face = s.face
        t.missed = 0
        t.hits++
        s.maleLogit?.let(t::addEvidence)
    }
}
