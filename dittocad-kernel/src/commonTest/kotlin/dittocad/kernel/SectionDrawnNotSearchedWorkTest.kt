package dittocad.kernel

import dittocad.kernel.blend.sectionNear
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The section a face cuts across a fillet that is a tube round a curve, between the two known ends of the fillet's
 * contacts, where the curve cannot be followed from an end. It is drawn across the tube where that holds, and where the
 * curve is lost on the way there is none; the region round it was searched first either way, to the most cells a search
 * may visit where there is none. Counted here are the cells.
 */
class SectionDrawnNotSearchedWorkTest {
    private val flat = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)

    /** A plane that all but touches the tube, crossing it at a slope of [SLOPE] all along the short section: 26,361 cells before. */
    @Test
    fun aSectionTooShallowToFollowIsDrawn() {
        val tube = Pipe(Ellipse(flat, 8.0, 5.0), 0.5, Plane(flat), 0.0)
        val (out, along) = tube.normal(MIDDLE) to tube.derivatives(MIDDLE).first.normalized()
        val x = (along - out * SLOPE).normalized()
        val plane = Plane(Frame(tube.point(MIDDLE), x, (out + along * SLOPE).normalized() cross x))
        val ends = listOf(-ASIDE, ASIDE).map { crossing(tube, plane, MIDDLE.y + it) }
        val before = TracingWork.cells
        val section = assertIs<SectionAcross>(sectionNear(tube, plane, ends.first(), tube.radius, Tolerance.DEFAULT, ends))
        assertEquals(0L, TracingWork.cells - before, "cells searched for a section that is drawn")
        val middle = section.point(section.parameter(tube.point(MIDDLE)))
        listOf(tube, plane).forEach { assertTrue(abs(it.signedDistance(middle)) <= Tolerance.DEFAULT.linear, "its middle is on $it") }
    }

    /** A plane across a tube wider than its curve bends, which folds over itself between the ends: 200,001 cells before. */
    @Test
    fun aSectionLostOnTheWayIsNotSearchedFor() {
        val tube = Pipe(Ellipse(flat, 2.0, 0.6), 0.3, Plane(flat), 0.0)
        val plane = Plane(Frame(Vec3(2.0, 0.0, 0.0), Vec3.X, Vec3.Z))
        val ends = listOf(0.4, 2.6).map { tube.point(Vec2(0.0, it)) }
        val before = TracingWork.cells
        assertFailsWith<FailureException> { sectionNear(tube, plane, ends.first(), tube.radius, Tolerance.DEFAULT, ends) }
        assertEquals(0L, TracingWork.cells - before, "cells searched for a section that is lost on the way")
    }

    /** Where [plane] crosses the line of [tube] along its curve at [round] it, near [MIDDLE]. */
    private fun crossing(tube: Pipe, plane: Plane, round: Double): Vec3 {
        val at = { along: Double -> tube.point(Vec2(along, round)) }
        var (low, high) = MIDDLE.x - NEAR to MIDDLE.x + NEAR
        val below = plane.signedDistance(at(low)) < 0.0
        repeat(HALVINGS) {
            val middle = (low + high) / 2
            if ((plane.signedDistance(at(middle)) < 0.0) == below) low = middle else high = middle
        }
        return at((low + high) / 2)
    }

    private companion object {
        val MIDDLE = Vec2(1.0, 1.0)
        const val SLOPE = 0.04
        const val ASIDE = 0.02
        const val NEAR = 0.1
        const val HALVINGS = 60
    }
}
