package dittocad.ui

import androidx.compose.material3.darkColorScheme
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The brief: nothing blocks the model when an edit fails; the last good result stays drawn, faded. A block's top sunk
 * 5 mm, then pushed down through the block, shows the block as it stands and, faded, the faces it had sunk.
 */
class LastGoodTest {
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
    private val sunk = Session(block.adding("sunk", FaceMoveFeature(FaceReference("F1.top"), "-5 mm")).first, "block")

    private fun Session.sinking(distance: String) =
        update(part.features.last().id) { it.copy(definition = (it.definition as FaceMoveFeature).copy(distance = distance)) }

    private fun Session.faded() = view.painted.bodies.filter { lastGood(it.id) }

    @Test
    fun whileNothingFailsNothingIsDrawnFaded() {
        assertEquals(emptyList(), sunk.evaluation.problems)
        assertEquals(sunk.view.shown, sunk.view.painted)
    }

    @Test
    fun anEditThatFailsLeavesTheFacesItChangedDrawnFadedAndOutOfReach() {
        sunk.sinking("-25 mm")
        assertTrue(sunk.evaluation.problems.isNotEmpty(), "it fails")
        val faded = sunk.faded().flatMap { it.mesh.faces }.map { it.face.name.value }
        assertTrue("F1.top" in faded, "the top as it stood, sunk: $faded")
        assertTrue(sunk.view.shown.bodies.none { lastGood(it.id) }, "nothing faded is there to pick")
        val painted = sunk.view.painted
        val nothingLit = Highlights(emptyList(), emptyList(), emptySet(), whole = false)
        val marks = marksOf(painted, nothingLit, PicksReach.ALL, darkColorScheme(), seeThrough = { false })
        val fadedMarks = painted.faces.filter { lastGood(it.body) }.map { marks[painted.idOf(it)] }
        assertTrue(fadedMarks.all { it != null && it.opacity < 1.0 }, "seen through: $fadedMarks")
    }

    @Test
    fun putRightNothingIsLeftFaded() {
        sunk.sinking("-25 mm")
        sunk.sinking("-8 mm")
        assertEquals(emptyList(), sunk.evaluation.problems)
        assertEquals(emptyList(), sunk.faded())
    }
}
