package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A drag taken past where the part builds, and back, before it is let go: the shape follows the pointer back, whatever
 * the handle, and what it is let go at is what the part holds, as if it had never gone past.
 */
class DragBackFromFailureTest {
    private val session: Session = run {
        val block = Solids.box(Vec3(LONG, WIDE, HIGH), "plate", Frame.WORLD).orThrow()
        val edge = block.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y) < 1e-9 && abs(edge.midpoint.z - HIGH) < 1e-9
        }
        val plate = Blends.fillet(block, listOf(edge), ROUND, "round").orThrow()
        Session(
            StepDocuments.read(
                StepExport.write("plate", listOf(StepSolid("plate", plate)), "2026-12-01T00:00:00"),
                "plate.step",
            ).document,
            "plate",
        )
    }

    private fun top(): FaceKey = session.scene.faces.filter { face ->
        face.face.surface is Plane && face.face.normalAt(face.face.edges.first().startVertex.position).z > 0.99
    }.maxBy { face -> face.face.edges.first().startVertex.position.z }

    private fun height() = session.scene.bodies.maxOf { shown -> shown.body.vertices.maxOf { it.position.z } }

    private fun radius() = (session.scene.faces.single { it.face.surface is Cylinder }.face.surface as Cylinder).radius

    /** Drags the handle [face] shows through [lengths], each taken from where it was pressed, as one gesture. */
    private fun dragThrough(face: FaceKey, lengths: List<(Double) -> Double>) {
        session.view.select(face)
        val (key, handles) = assertNotNull(handlesShown(session))
        val handle = handles.single()
        session.beginGesture()
        lengths.forEach { length ->
            session.dragTo(key, checkNotNull(handle.drag(length(handle.length))) { "the handle takes ${length(handle.length)}" })
        }
        session.endGesture()
    }

    @Test
    fun aTopPushedThroughThePlateAndBackFollowsThePointerBack() {
        dragThrough(top(), listOf({ it - HIGH * 2 }, { it + UP }))
        assertEquals(emptyList(), session.evaluation.problems, "back where it builds, nothing fails")
        assertEquals(HIGH + UP, height(), 1e-6, "the top followed the pointer back")
    }

    @Test
    fun aRoundMadeTooLargeAndBackFollowsThePointerBack() {
        val round = session.scene.faces.single { it.face.surface is Cylinder }
        dragThrough(round, listOf({ it * LONG / ROUND }, { it * SMALLER / ROUND }))
        assertEquals(emptyList(), session.evaluation.problems, "back where it builds, nothing fails")
        assertEquals(SMALLER, radius(), 1e-6, "the round followed the pointer back")
    }

    @Test
    fun aStepPastWhereThePartBuildsKeepsItsLastGoodShapeWithTheRefusalMarked() {
        val face = top()
        session.view.select(face)
        val (key, handles) = assertNotNull(handlesShown(session))
        val handle = handles.single()
        session.beginGesture()
        session.dragTo(key, checkNotNull(handle.drag(handle.length - HIGH * 2)))
        assertEquals(HIGH, height(), 1e-6, "the part keeps showing its last good shape")
        val refused = session.evaluation.problems
        assertTrue(refused.isNotEmpty(), "the refusal is marked")
        val failed = refused.mapTo(HashSet()) { it.feature }
        val round = session.part.features.single { it.definition is BlendFeature }.id
        assertEquals(1, failed.size, "only the step's own refusal, nothing it took with it")
        assertTrue(round !in failed, "the round the step took the edges of says nothing")
        session.endGesture()
        val anew = Session(session.document, "plate")
        assertEquals(
            anew.evaluation.problems.map { it.message },
            session.evaluation.problems.map { it.message },
            "let go there, the part fails as the document made anew does",
        )
        assertEquals(anew.scene.bodies.size, session.scene.bodies.size, "and shows as it does")
    }

    @Test
    fun aDragTakenPastAndBackIsOneEditToUndo() {
        val before = session.document
        dragThrough(top(), listOf({ it - HIGH * 2 }, { it + UP }))
        assertTrue(session.canUndo, "the drag is an edit")
        session.undo()
        assertEquals(before, session.document, "one undo takes all of it back")
    }

    private companion object {
        const val LONG = 40.0
        const val WIDE = 30.0
        const val HIGH = 10.0
        const val ROUND = 2.0
        const val UP = 5.0
        const val SMALLER = 1.5
    }
}
