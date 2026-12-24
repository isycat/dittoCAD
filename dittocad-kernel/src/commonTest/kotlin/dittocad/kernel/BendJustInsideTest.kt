package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.justInside
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.bending
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A file's round written as a B-spline that stops a hair short of the edges its face ends on: past its border the surface
 * runs on straight, and the bend of the face there is the round's all the same.
 */
class BendJustInsideTest {
    private val radius = 2.0
    private val short = 1e-5

    /** The round along the top edge at x 10 of a box 10 by 20 by 5 as a B-spline, [short] of an angle short of either rail. */
    private fun shortRound(): Pair<Face, Face> {
        val plate = box(10.0, 20.0, 5.0, name = "plate")
        val edge = plate.edges.single { it.midpoint.distanceTo(Vec3(10.0, 10.0, 5.0)) < Tolerance.DEFAULT.linear }
        val body = Blends.fillet(plate, listOf(edge), radius, "round").orThrow()
        val round = body.faces.single { it.surface is Cylinder }
        val at = { angle: Double, reach: Double, y: Double ->
            Vec3(8.0 + radius * reach * cos(angle), y, 3.0 + radius * reach * sin(angle))
        }
        val half = (PI / 2 - 2 * short) / 2
        val across = { y: Double -> listOf(at(short, 1.0, y), at(PI / 4, 1.0 / cos(half), y), at(PI / 2 - short, 1.0, y)) }
        val weights = listOf(1.0, cos(half), 1.0)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val ends = listOf(across(0.0), across(20.0))
        val spline = BSplineSurface(1, 2, listOf(0.0, 0.0, 1.0, 1.0), knots, ends, listOf(weights, weights))
        val outward = Vec3(1.0, 0.0, 1.0).normalized()
        val forward = (spline.gradient(at(PI / 4, 1.0, 10.0)) dot outward) > 0.0
        val top = body.faces.single { face -> face.edges.any { it in round.edges } && face.normalAt(face.edges.first().midpoint).z > 0.9 }
        return Face(spline, forward, round.loops, round.name) to top
    }

    @Test
    fun theBendAtAnEdgePastTheBorderIsTheFacesOwn() {
        val (round, top) = shortRound()
        val rails = round.edges.filter { it.curve is Line }
        assertEquals(2, rails.size, "its two rails")
        rails.forEach { rail ->
            assertTrue(abs(round.surface.bending(rail.midpoint).sharpest) < 0.1 / radius, "on the edge the run-on's straight bend")
            val inside = round.justInside(rail, Tolerance.DEFAULT)
            assertNear(1.0 / radius, abs(round.surface.bending(inside).sharpest), relative = 1e-3, what = "the bend:")
        }
        assertTrue(smoothAlong(rails.single { it in top.edges }, round, top, Tolerance.DEFAULT), "it runs smoothly into the top")
    }
}
