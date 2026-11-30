package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A step of a face drag whose evaluation comes after a later step was asked is shown when it comes: the engine works
 * one step at a time, and on a large file the pointer has always moved on by then, so a step dropped for a later one
 * left the face where the drag began until the pointer stopped.
 */
class DragStepShownTest {
    // A 40 x 30 block from the origin, 20 tall.
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    /** Evaluations whose drag steps wait until [next] runs the oldest: the step under way when a later one is asked. */
    private class OneAtATime : Evaluations {
        private val waiting = ArrayDeque<() -> Unit>()

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = done(ended(work))

        override fun <T : Any> runApart(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }

        fun next() = waiting.removeFirst()()
    }

    private fun Session.volume() = MassProperties.of(evaluation.bodies.values.single()).volume

    @Test
    fun aStepThatComesAfterALaterOneWasAskedIsShown() {
        val evaluations = OneAtATime()
        val session = Session(block, "block", evaluations = evaluations)
        val top = session.view.shown.faces.first { key ->
            key.face.surface is Plane && key.face.normalAt(key.face.edges.first().midpoint).distanceTo(Vec3.Z) < 1e-9
        }
        session.view.select(top)
        session.beginGesture()
        assertTrue(session.dragPickedFace(STEP), "the top drags")
        assertTrue(session.dragPickedFace(STEP), "and drags on")
        evaluations.next()
        assertEquals(AREA * (HEIGHT + STEP), session.volume(), 1e-6, "the first step shown as it comes, the second asked already")
        evaluations.next()
        assertEquals(AREA * (HEIGHT + 2 * STEP), session.volume(), 1e-6, "then the second")
        session.endGesture()
    }

    private companion object {
        const val STEP = 1.0
        const val AREA = 40.0 * 30.0
        const val HEIGHT = 20.0
    }
}
