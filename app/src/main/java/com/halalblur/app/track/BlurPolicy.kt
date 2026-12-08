package com.halalblur.app.track

import com.halalblur.app.settings.BlurTarget
import com.halalblur.app.settings.NsfwMode
import com.halalblur.app.settings.Settings

/**
 * Decides whether a tracked person is blurred. Blurring is the default; a person is only left
 * unblurred once the gender model is confidently sure they are not who the user chose to blur.
 */
object BlurPolicy {
    /** Face readings needed before anyone is left unblurred. */
    const val MIN_FACE_READINGS = 2

    /** Once unblurred, the score must fall this far below the threshold before blurring again (no flicker). */
    const val CLEAR_HYSTERESIS = 1.5f

    /**
     * Records on the track whether this person may now be left unblurred. Call once per analysed frame,
     * before asking [shouldBlur]: the hysteresis depends on what was decided last time.
     */
    fun updateCleared(t: Track, s: Settings) {
        if (forcedByExplicit(t, s)) return
        val sign = unblurSign(s.target) ?: return
        val score = sign * t.maleScore
        val unblurAt = s.strictness.unblurAt
        t.cleared = when {
            t.observations < MIN_FACE_READINGS -> false
            t.cleared -> score >= unblurAt - CLEAR_HYSTERESIS
            else -> score >= unblurAt
        }
    }

    /** Whether to blur this person now. Changes nothing, so it can be asked any number of times. */
    fun shouldBlur(t: Track, s: Settings): Boolean {
        if (forcedByExplicit(t, s)) return true
        val sign = unblurSign(s.target) ?: return true
        if (t.cleared) return false
        // Not confidently the other gender. Blur unless the user only wants confident matches blurred.
        return s.blurUncertain || (t.observations > 0 && sign * t.maleScore <= -Track.LABEL)
    }

    private fun forcedByExplicit(t: Track, s: Settings) = t.explicit && s.nsfw != NsfwMode.OFF

    /**
     * +1: the person must be confidently male to be left unblurred; -1: confidently female;
     * null: nobody is left unblurred.
     */
    private fun unblurSign(target: BlurTarget): Float? = when (target) {
        BlurTarget.EVERYONE -> null
        BlurTarget.WOMEN -> 1f
        BlurTarget.MEN -> -1f
    }
}
