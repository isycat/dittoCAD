package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A face dragged by its arrow while the steps of the drag are evaluated behind it (owner reports 145 and 146: the round
 * table's top on the Wabeco support flung 818 mm by one drag, then refused): each step moves the face to where the
 * pointer is, however far behind the shown evaluation is, and a face dragged back to where it was holds no move.
 */
class FaceDragBehindTest {
    // A 40 x 30 block from the origin, 20 tall.
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    /** Evaluations whose drag steps are evaluated only when [catchUp] says: the window shows the last evaluated meanwhile. */
    private class Behind : Evaluations {
        private var waiting: (() -> Unit)? = null

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting = null
            done(ended(work))
        }

        override fun <T : Any> runApart(work: () -> T, done: (Result<T>) -> Unit) {
            // A later step supersedes this one, as the engine's runs do.
            waiting = { done(ended(work)) }
        }

        fun catchUp() {
            waiting?.also { waiting = null }?.invoke()
        }
    }

    private fun opened(evaluations: Behind): Session = Session(block, "block", evaluations = evaluations).also { session ->
        val top = session.view.shown.faces.first { key ->
            key.face.surface is Plane && key.face.normalAt(key.face.edges.first().midpoint).distanceTo(Vec3.Z) < 1e-9
        }
        session.view.select(Selection.Faces(listOf(top)))
        assertTrue(Workspace(session).runCommand(MoveCommands.MOVE))
    }

    // Drags the top's arrow through each of [steps], millimetres from where it began, the evaluation caught up after
    // every [caughtUpEvery] steps; then lets go and applies the move.
    private fun Session.dragTop(evaluations: Behind, steps: List<Double>, caughtUpEvery: Int) {
        val (feature, handles) = assertNotNull(handlesShown(this))
        val arrow = handles.filter { !it.ring }.first { (it.direction.normalized() dot Vec3.Z) > 1 - 1e-9 }
        beginGesture()
        steps.forEachIndexed { k, by ->
            dragTo(feature, assertNotNull(arrow.drag(arrow.length + by)))
            if ((k + 1) % caughtUpEvery == 0) evaluations.catchUp()
        }
        endGesture()
        applyMove()
    }

    private fun Session.volume() = MassProperties.of(evaluation.bodies.values.single()).volume

    @Test
    fun aFaceDraggedAheadOfItsEvaluationGoesWhereThePointerIs() {
        listOf(1, 3, 1000).forEach { every ->
            val evaluations = Behind()
            val session = opened(evaluations)
            session.dragTop(evaluations, (1..10).map { it.toDouble() }, every)
            assertEquals(emptyList(), session.evaluation.problems, "caught up every $every steps")
            assertEquals(40.0 * 30.0 * 30.0, session.volume(), 1e-6, "the top 10 up, caught up every $every steps")
            val moved = session.part.features.single().faceLocations.single().location
            assertEquals(listOf("0 mm", "0 mm", "10 mm"), moved, "caught up every $every steps")
        }
    }

    @Test
    fun aFaceDraggedBackToWhereItWasHoldsNoMove() {
        listOf(1, 1000).forEach { every ->
            val evaluations = Behind()
            val session = opened(evaluations)
            session.dragTop(evaluations, listOf(2.0, 5.0, 3.0, 0.0), every)
            assertEquals(40.0 * 30.0 * 20.0, session.volume(), 1e-6, "the top where it was, caught up every $every steps")
            assertEquals(emptyList(), session.part.features.single().faceLocations, "no move of the top kept, every $every steps")
        }
    }
}
