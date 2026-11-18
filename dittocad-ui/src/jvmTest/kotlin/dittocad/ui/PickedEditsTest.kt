package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A face picked is dragged by its handle and chamfered on an edge as a user would: what the UI check does after its click. */
class PickedEditsTest {
    private fun block(): Session {
        val (part, block) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        return Session(part, "block").also { session ->
            session.view.select(session.scene.faces.first { makerOf(it.face.name) == block && it.face.name.value.endsWith("top") })
        }
    }

    @Test
    fun aPickedFaceIsDraggedByItsHandle() {
        val session = block()
        val before = session.part
        assertTrue(session.dragPickedFace(2.0))
        assertTrue(session.part != before, "the drag changed the part: ${session.part.features.map { it.definition::class.simpleName }}")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun aChamferThatFailsAsItIsMadeIsNotTakenForAnother() {
        // Report 406: a chamfer larger than the block, refused as it is made and so not kept, after a face drag: the
        // part's last feature is then the drag's, never the chamfer.
        val session = block()
        assertTrue(session.dragPickedFace(2.0))
        val before = session.part.features.map { it.id }
        // Kept open to put right (report 637); cancelled, it goes, and nothing else with it.
        session.chamferPickedEdge("500 mm")
        session.cancelTool()
        assertEquals(before, session.part.features.map { it.id }, "nothing else taken for it")
    }

    @Test
    fun anEdgeOfAPickedFaceIsChamfered() {
        val session = block()
        val chamfer = assertNotNull(session.chamferPickedEdge("1 mm"))
        assertTrue(session.part.feature(chamfer).definition is BlendFeature)
        assertEquals(emptyList(), session.evaluation.problems)
        session.view.select(Selection.Empty)
        assertNull(session.chamferPickedEdge("1 mm"), "nothing picked, nothing chamfered")
        assertFalse(session.dragPickedFace(1.0), "nor dragged")
        assertTrue(session.part.features.none { it.definition is FaceMoveFeature })
    }
}
