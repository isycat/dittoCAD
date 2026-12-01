package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Problem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A failure is marked on the part, never at a point the kernel names off it (Wabeco: a fillet of the Plateau made far
 * too large was refused at a point 496 mm out, and marked on the drill's head): there it is marked where the element
 * that failed is at work.
 */
class FailureMarkerOnThePartTest {
    private val made = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"))
    private val session = Session(made.first, "block")

    @Test
    fun aPointOffThePartIsMarkedWhereItsElementIsAtWork() {
        session.refuse(Problem("refused", feature = made.second, at = listOf(Vec3(FAR, 0.0, 0.0))))
        val failure = session.failing.first()
        assertTrue(failure.at.none { it.x > FAR / 2 }, "marked at ${failure.at}")
        assertTrue(failure.faces.isNotEmpty() || failure.at.isNotEmpty(), "marked nowhere")
    }

    @Test
    fun aPointOnThePartIsMarkedThere() {
        val on = Vec3(1.0, 1.0, 1.0)
        session.refuse(Problem("refused", feature = made.second, at = listOf(on)))
        assertEquals(listOf(on), session.failing.first().at)
    }

    private companion object {
        const val FAR = 496.0
    }
}
