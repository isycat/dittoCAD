package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DEGREE = 3
private const val STEPS = 9

/** How far past the patch's end, or off it, a point is tried: many times the tolerance, and well within a file's loose fit. */
private const val PAST = 5e-5

/** How far past its patch a face's edge is drawn: less than a point may lie off the surface and still be taken for one of it. */
private const val DRAWN_PAST = 8e-5

/**
 * A ruled patch, straight along u and curved along v, bounded by its own four sides, as each turn of a coil a file
 * sweeps. Past its end the surface runs on straight, so a line that misses the face meets the surface there, a little
 * off the face's edge: that point was taken for one of the face, a ray counted a wall it never passed through, and a
 * point inside the coil was given as outside it (a public motor encoder cut in two lost a piece of its section).
 */
class PastPatchEndTest {
    private val rows = listOf(
        listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.5, 1.0, 1.0), Vec3(-0.5, 2.0, 2.0), Vec3(0.0, 3.0, 3.0)),
        listOf(Vec3(4.0, 0.0, 0.5), Vec3(4.5, 1.5, 1.0), Vec3(3.5, 2.0, 2.5), Vec3(4.0, 3.5, 3.0)),
    )
    private val along = List(DEGREE + 1) { 0.0 } + List(DEGREE + 1) { 1.0 }
    private val surface = BSplineSurface(1, DEGREE, listOf(0.0, 0.0, 1.0, 1.0), along, rows)

    private val face = run {
        val corners = listOf(rows[0].first(), rows[1].first(), rows[1].last(), rows[0].last()).map(::Vertex)
        val sides = listOf(
            BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(rows[0].first(), rows[1].first())),
            BSplineCurve(DEGREE, along, rows[1]),
            BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(rows[1].last(), rows[0].last())),
            BSplineCurve(DEGREE, along, rows[0].reversed()),
        )
        Face(
            surface,
            true,
            listOf(Loop(sides.indices.map { Coedge(Edge(sides[it], 0.0, 1.0, corners[it], corners[(it + 1) % corners.size]), true) })),
            FaceName("turn"),
        )
    }

    /** The face with its side at u = 0 drawn [by] past the patch's end, on the surface run on straight. */
    private fun drawnPast(by: Double): Face {
        val out = { v: Double -> (surface.point(Vec2(0.0, v)) - surface.point(Vec2(1.0, v))).normalized() * by }
        val moved = rows[0].indices.map { rows[0][it] + out(it.toDouble() / DEGREE) }
        val corners = listOf(moved.first(), rows[1].first(), rows[1].last(), moved.last()).map(::Vertex)
        val sides = listOf(
            BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(moved.first(), rows[1].first())),
            BSplineCurve(DEGREE, along, rows[1]),
            BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(rows[1].last(), moved.last())),
            BSplineCurve(DEGREE, along, moved.reversed()),
        )
        return Face(
            surface,
            true,
            listOf(Loop(sides.indices.map { Coedge(Edge(sides[it], 0.0, 1.0, corners[it], corners[(it + 1) % corners.size]), true) })),
            FaceName("drawn past"),
        )
    }

    private fun stations() = (1 until STEPS).map { it.toDouble() / STEPS }

    @Test
    fun aPointWhereTheSurfaceRunsOnPastThePatchIsOutsideItsFace() {
        stations().forEach { v ->
            listOf(0.0 to 1.0, 1.0 to 0.0).forEach { (end, other) ->
                val out = (surface.point(Vec2(end, v)) - surface.point(Vec2(other, v))).normalized()
                val past = surface.point(Vec2(end, v)) + out * PAST
                assertEquals(Containment.OUTSIDE, face.locate(past, Tolerance.DEFAULT), "$past, past the end u = $end at v = $v")
            }
        }
    }

    @Test
    fun aPointOverThePatchStaysInsideItsFace() {
        stations().forEach { v ->
            listOf(0.0, 1.0).forEach { end ->
                val inward = Vec2(end + (0.5 - end) * 1e-3, v)
                listOf(0.0, PAST, -PAST).forEach { off ->
                    val near = surface.point(inward) + surface.normal(inward) * off
                    assertEquals(Containment.INSIDE, face.locate(near, Tolerance.DEFAULT), "$near, $off off the patch at $inward")
                }
            }
        }
    }

    /** A face whose own edge is drawn past the patch, as a face made anew to meet its neighbour is, holds the surface carried on that far. */
    @Test
    fun aFaceDrawnPastThePatchHoldsTheSurfaceCarriedOnAsFarAsItsEdge() {
        val face = drawnPast(DRAWN_PAST)
        stations().forEach { v ->
            val out = (surface.point(Vec2(0.0, v)) - surface.point(Vec2(1.0, v))).normalized()
            val within = surface.point(Vec2(0.0, v)) + out * (DRAWN_PAST / 2)
            assertEquals(Containment.INSIDE, face.locate(within, Tolerance.DEFAULT), "$within, half way to the edge drawn past the end")
        }
    }
}
