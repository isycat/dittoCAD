package dittocad.model

import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.cuts
import dittocad.model.evaluation.length
import dittocad.model.evaluation.moving
import dittocad.model.evaluation.renamedFor
import dittocad.model.evaluation.word
import kotlin.test.Test
import kotlin.test.assertEquals

/** A face move is an extension or a cut by the sign of its distance, shown as a length never negative (regression case 283). */
class FaceMoveWordsTest {
    private fun move(distance: String) = FaceMoveFeature(FaceReference("F1.top"), distance)

    @Test
    fun theSignSaysWhichAndTheLengthIsNeverNegative() {
        assertEquals(listOf(false, true, true), listOf("5 mm", "-5 mm", "-(a + 2 mm)").map { move(it).cuts })
        assertEquals(listOf("extension", "cut"), listOf("5 mm", "-5 mm").map { move(it).word })
        val written = listOf("5 mm", "-5 mm", "-(a + 2 mm)", "-((a) + (b))")
        assertEquals(listOf("5 mm", "5 mm", "a + 2 mm", "(a) + (b)"), written.map { move(it).length })
        assertEquals("-7 mm", move("5 mm").moving(cut = true, "7 mm").distance)
        assertEquals("-(a + 2 mm)", move("5 mm").moving(cut = true, "a + 2 mm").distance)
        assertEquals("a + 2 mm", move("-5 mm").moving(cut = false, "a + 2 mm").distance)
    }

    @Test
    fun aMoveKeepingTheNameItWasGivenIsRenamedForWhatItBecomes() {
        val given = Feature(FeatureId("F2"), "extension", move("5 mm"))
        assertEquals("cut", renamedFor(given, move("-1 mm")).name)
        val named = given.copy(name = "lip")
        assertEquals("lip", renamedFor(named, move("-1 mm")).name, "a name the user gave stays")
    }
}
