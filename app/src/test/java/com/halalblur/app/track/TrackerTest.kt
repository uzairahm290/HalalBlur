package com.halalblur.app.track

import com.halalblur.app.ml.Box
import com.halalblur.app.ml.Face
import com.halalblur.app.ml.Gender
import com.halalblur.app.ml.PersonDetection
import com.halalblur.app.settings.BlurTarget
import com.halalblur.app.settings.Settings
import com.halalblur.app.settings.Strictness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerTest {
    private val ms = 1_000_000L

    @Test
    fun faceIsAttachedToTheBodyThatContainsIt() {
        val persons = listOf(PersonDetection(Box(0f, 0f, 100f, 300f), 0.9f), PersonDetection(Box(150f, 0f, 250f, 300f), 0.8f))
        val faces = listOf(Face(Box(170f, 20f, 210f, 70f), 0.9f, -5f))
        val s = SubjectFusion.fuse(persons, faces, 400, 400)
        assertEquals(2, s.size)
        assertNull(s.first { it.box.left < 120f }.maleLogit)
        assertEquals(-5f, s.first { it.box.left >= 120f }.maleLogit!!, 0f)
    }

    @Test
    fun faceWithoutBodyBecomesHeadRegion() {
        val s = SubjectFusion.fuse(emptyList(), listOf(Face(Box(100f, 100f, 140f, 150f), 0.9f, 3f)), 400, 400)
        assertEquals(1, s.size)
        assertTrue(s[0].box.width > 40f && s[0].box.height > 50f)
    }

    @Test
    fun genderIsRememberedWhenFaceDisappears() {
        val tr = Tracker()
        var box = Box(0f, 0f, 100f, 300f)
        tr.update(listOf(Subject(box, 0.9f, -6f, null)), 0)
        assertEquals(Gender.FEMALE, tr.active.single().gender)
        // Person turns away and walks right: no face, but the same track keeps its label.
        for (i in 1..5) {
            box = box.offset(10f, 0f)
            tr.update(listOf(Subject(box, 0.9f, null, null)), i * 100 * ms)
        }
        val t = tr.active.single()
        assertEquals(Gender.FEMALE, t.gender)
        assertTrue("velocity should be ~100 px/s, was ${t.vx}", t.vx in 60f..140f)
    }

    @Test
    fun oneWeakContraryFrameDoesNotFlipGender() {
        val tr = Tracker()
        val box = Box(0f, 0f, 100f, 300f)
        tr.update(listOf(Subject(box, 0.9f, 6f, null)), 0)
        tr.update(listOf(Subject(box, 0.9f, -2.5f, null)), 100 * ms)
        assertEquals(Gender.MALE, tr.active.single().gender)
    }

    @Test
    fun lostTrackCoastsThenExpires() {
        val tr = Tracker()
        tr.update(listOf(Subject(Box(0f, 0f, 100f, 300f), 0.9f, null, null)), 0)
        tr.update(emptyList(), 300 * ms)
        assertNotNull(tr.active.singleOrNull())
        tr.update(emptyList(), 900 * ms)
        assertTrue(tr.active.isEmpty())
    }
}

class FusionAbsorbTest {
    @Test
    fun partialBodyBoxJoinsThePersonWhoseFaceWasSeen() {
        // Full body with a male face, plus a second legs-only box from a tile.
        val persons = listOf(
            PersonDetection(Box(0f, 0f, 100f, 300f), 0.8f),
            PersonDetection(Box(10f, 180f, 95f, 300f), 0.7f),
        )
        val faces = listOf(Face(Box(30f, 10f, 70f, 60f), 0.9f, 6f))
        val s = SubjectFusion.fuse(persons, faces, 400, 400)
        assertEquals(1, s.size)
        assertEquals(6f, s.single().maleLogit!!, 0f)
    }

    @Test
    fun separatePeopleStaySeparate() {
        val persons = listOf(PersonDetection(Box(0f, 0f, 100f, 300f), 0.8f), PersonDetection(Box(200f, 0f, 300f, 300f), 0.8f))
        val faces = listOf(Face(Box(30f, 10f, 70f, 60f), 0.9f, 6f))
        val s = SubjectFusion.fuse(persons, faces, 400, 400)
        assertEquals(2, s.size)
        assertNull(s.first { it.box.left >= 150f }.maleLogit)
    }
}

class StrictnessTest {
    private val box = Box(0f, 0f, 100f, 300f)

    private fun track(vararg logits: Float): Track {
        val tr = Tracker()
        logits.forEachIndexed { i, l -> tr.update(listOf(Subject(box, 0.9f, l, null)), i * 100_000_000L) }
        return tr.active.single()
    }

    /** One frame's decision, in the order the pipeline makes it. */
    private fun blurs(t: Track, s: Settings): Boolean {
        BlurPolicy.updateCleared(t, s)
        return BlurPolicy.shouldBlur(t, s)
    }

    @Test
    fun askingWhetherToBlurChangesNothing() {
        val t = track(6f, 6f)
        val s = Settings(target = BlurTarget.WOMEN)
        assertTrue(BlurPolicy.shouldBlur(t, s))
        assertFalse(t.cleared)
        BlurPolicy.updateCleared(t, s)
        assertTrue(t.cleared)
        assertFalse(BlurPolicy.shouldBlur(t, s))
    }

    @Test
    fun repeatedWeakReadingDoesNotBecomeCertainty() {
        // The woman in the failing TikTok screenshot read as +1.9 (87% male) every frame.
        val t = track(1.9f, 1.9f, 1.9f, 1.9f, 1.9f, 1.9f)
        assertEquals(1.9f, t.maleScore, 0.01f)
        assertTrue("must stay blurred in Women mode", blurs(t, Settings(target = BlurTarget.WOMEN)))
    }

    @Test
    fun confidentManIsUnblurredOnlyAfterTwoReadings() {
        val once = track(6f)
        assertTrue(blurs(once, Settings(target = BlurTarget.WOMEN)))
        val twice = track(6f, 6f)
        assertFalse(blurs(twice, Settings(target = BlurTarget.WOMEN)))
        // In Men mode the same person is blurred.
        assertTrue(blurs(track(6f, 6f), Settings(target = BlurTarget.MEN)))
    }

    @Test
    fun stricterSettingNeedsMoreConfidenceToUnblur() {
        val s = Settings(target = BlurTarget.WOMEN)
        assertFalse(blurs(track(3.5f, 3.5f), s.copy(strictness = Strictness.BALANCED)))
        assertTrue(blurs(track(3.5f, 3.5f), s.copy(strictness = Strictness.STRICT)))
    }

    @Test
    fun unblurredPersonDoesNotFlickerOnOneWeakReading() {
        val tr = Tracker()
        val s = Settings(target = BlurTarget.WOMEN)
        listOf(5f, 5f).forEachIndexed { i, l -> tr.update(listOf(Subject(box, 0.9f, l, null)), i * 100_000_000L) }
        assertFalse(blurs(tr.active.single(), s))
        tr.update(listOf(Subject(box, 0.9f, 1f, null)), 300_000_000L) // average drops to 3.4, above 3.0 - 1.5
        assertFalse(blurs(tr.active.single(), s))
    }

    @Test
    fun newPersonThresholdFollowsSetting() {
        val weak = listOf(Subject(Box(0f, 0f, 100f, 300f), 0.4f, null, null))
        assertTrue(Tracker(highScore = 0.45f).update(weak, 0).isEmpty())
        assertEquals(1, Tracker(highScore = 0.35f).update(weak, 0).size)
    }
}
