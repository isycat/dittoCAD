package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.locking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * Every lock asks one question (owner, 2026-11-20): a locked parameter and a locked volume an edit would change ask the
 * same "name is locked", with the same line under it and the same answers, Unlock and Dismiss; Unlock unlocks it.
 */
class UnlockQuestionTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm")

    @Test
    fun aLockedVolumeAndALockedParameterAskTheSameQuestion() {
        val session = Session(Part().adding("plate", plate).first, "lock")
        val id = session.part.features.single().id
        session.change(session.part.locking(id, true))
        session.change(session.part.updating(id) { it.copy(definition = plate.copy(distance = "30 mm")) })
        val volume = requireNotNull(session.question())
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        sample.view.unlockOffer = Unlocking.OfParameter("thickness")
        val parameter = requireNotNull(sample.question())
        assertEquals("plate is locked", volume.text)
        assertEquals("thickness is locked", parameter.text)
        assertEquals(listOf("Unlock", "Dismiss"), volume.answers.map { it.label })
        assertEquals(volume.answers.map { it.label }, parameter.answers.map { it.label }, "one card, one wording")
        assertEquals(volume.tag, parameter.tag)
        assertNull(session.view.refused, "no That was not done card")
        volume.answers.first().give()
        assertFalse(session.part.feature(id).locked, "Unlock unlocks it")
        assertNull(session.question())
    }
}
