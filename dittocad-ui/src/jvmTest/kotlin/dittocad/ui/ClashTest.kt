package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Parts placed into each other's space: said in the inspector and drawn in red where they overlap, out of the pointer's reach. */
class ClashTest {
    private val p2 = PartId("P2")

    // Two 10 mm cubes, the second placed half into the first.
    private val session = Session(
        Document().updatingPart(PartId("P1")) {
            it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
        }.addingPart("Other").let { (two, other) ->
            two.updatingPart(other) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
        }.let { Joining.placing(it, mapOf(p2 to Transform.translation(Vec3(5.0, 0.0, 0.0)))) },
        "clashing",
    ).also { it.view.enterPart(null) }

    @Test
    fun cubesPlacedHalfIntoEachOtherClashAndTheOverlapIsDrawnButNotPicked() {
        assertEquals(listOf("Part 1 and Other overlap by ${Units.written.length(500.0)}\u00b3"), session.clashesOf(p2))
        val overlap = session.view.shown.faces.filter { clashing(it.body) }
        assertTrue(overlap.isNotEmpty(), "drawn")
        assertTrue(overlap.none { session.view.reaches(it) }, "not picked")
        assertFalse(session.view.inPart)
    }
}
