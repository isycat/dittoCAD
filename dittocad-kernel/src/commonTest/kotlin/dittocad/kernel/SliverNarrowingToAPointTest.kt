package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A sliver whose patch narrows to a point, as a file writes the end of a fillet between two others: its long edges stop
 * a ten-thousandth of the way short of the point, where the patch is already no wider than rounding, and the corner they
 * share is written a little beside them both. The step from an edge's end to that corner ran thousands of the patch's
 * widths across it, and a sliver of a hundredth of a square millimetre measured thousands, its solid's volume with it.
 */
class SliverNarrowingToAPointTest {
    @Test
    fun itsAreaIsItsOwnWhereTheCornerLiesBesideItsEdges() {
        listOf(0.0, BESIDE, -BESIDE).forEach { beside ->
            listOf(true, false).forEach { alongV ->
                assertEquals(WIDE * LONG / 3, sliver(beside, alongV).measure.area, 1e-6, "corner $beside beside, along v $alongV")
            }
        }
    }

    /** `WIDE (1 − v)²` wide at `LONG v` along, its point at the end of v, or of u where not [alongV]. */
    private fun sliver(beside: Double, alongV: Boolean): Face {
        val ends = listOf(0.0, 0.0, 1.0, 1.0)
        val cubic = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val foot = listOf(Vec3(0.0, 0.0, 0.0), Vec3(LONG / 2, 0.0, 0.0), Vec3(LONG, 0.0, 0.0))
        val rim = listOf(Vec3(0.0, WIDE, 0.0), Vec3(LONG / 2, 0.0, 0.0), Vec3(LONG, 0.0, 0.0))
        val patch = if (alongV) {
            BSplineSurface(1, 2, ends, cubic, listOf(foot, rim))
        } else {
            BSplineSurface(2, 1, cubic, ends, foot.zip(rim) { a, b -> listOf(a, b) })
        }
        val (first, second) = Vertex(foot.first()) to Vertex(rim.first())
        val corner = Vertex(Vec3(LONG * STOP, beside, 0.0))
        val loop = Loop(
            listOf(
                Coedge(Edge(Line(foot.first(), Vec3.X), 0.0, LONG * STOP, first, corner), true),
                Coedge(Edge(BSplineCurve(2, cubic, rim), 0.0, STOP, second, corner), false),
                Coedge(Edge(Line(rim.first(), -Vec3.Y), 0.0, WIDE, second, first), true),
            ),
        )
        return Face(patch, alongV, listOf(loop), FaceName("sliver"))
    }

    private companion object {
        const val WIDE = 0.016
        const val LONG = 1.8

        /** How far along its patch the sliver's long edges run. */
        const val STOP = 0.9999

        /** How far the corner is written beside the edges that end at it. */
        const val BESIDE = 1.8e-4
    }
}
