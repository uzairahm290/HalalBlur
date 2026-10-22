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

    fun shouldBlur(t: Track, s: Settings): Boolean {
        if (t.explicit && s.nsfw != NsfwMode.OFF) return true
        // +1: the person must be confidently male to be left unblurred; -1: confidently female.
        val sign = when (s.target) {
            BlurTarget.EVERYONE -> return true
            BlurTarget.WOMEN -> 1f
            BlurTarget.MEN -> -1f
        }
        val score = sign * t.maleScore
        val unblurAt = s.strictness.unblurAt
        t.cleared = when {
            t.observations < MIN_FACE_READINGS -> false
            t.cleared -> score >= unblurAt - CLEAR_HYSTERESIS
            else -> score >= unblurAt
        }
        if (t.cleared) return false
        // Not confidently the other gender. Blur unless the user only wants confident matches blurred.
        return s.blurUncertain || (t.observations > 0 && score <= -Track.LABEL)
    }
}
