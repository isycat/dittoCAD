package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Every size a tool sets starts at 0, and 0 is no failure (owner, 2026-11-20): an extrusion of a sketch or of a face
 * starts 0 deep, makes nothing and shows no problem, and its arrow is there at 0 to drag it out.
 */
class ZeroStartTest {
    private fun distanceOf(session: Session) = (session.part.features.last().definition as ExtrudeFeature).distance

    private fun depthArrow(session: Session) =
        assertNotNull(handlesShown(session), "its arrows").second.single { it.name == HandleName.DISTANCE }

    @Test
    fun anExtrusionOfASketchStartsAt0WithNoProblemAndItsArrowDragsItOut() {
        val session = Session(Part(), "zero")
        session.newSketch()
        val sketch = checkNotNull(session.view.sketch.feature)
        session.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(5.0, 0.0)) }
        session.sweepSketch(sketch, Sweep.EXTRUDE)
        val made = session.part.features.last()
        assertEquals("0 mm", distanceOf(session), "0 to start")
        assertEquals(emptyList(), session.evaluation.problems, "0 is no failure")
        val arrow = depthArrow(session)
        assertTrue(arrow.drags, "its arrow drags at 0")
        session.dragTo(made.id, checkNotNull(arrow.drag(arrow.length + 5)))
        assertEquals("5 mm", distanceOf(session), "dragged out 5 mm")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun anExtrusionOfAFaceStartsAt0WithNoProblemAndItsArrowStandsOnTheFace() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val top = session.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") }
        session.extrudeFrom(top)
        assertEquals("0 mm", distanceOf(session))
        assertEquals(emptyList(), session.evaluation.problems)
        assertTrue(depthArrow(session).drags, "its arrow is there at 0, on the face")
    }
}
