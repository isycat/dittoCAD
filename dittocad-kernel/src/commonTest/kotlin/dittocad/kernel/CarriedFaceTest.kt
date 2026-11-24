package dittocad.kernel

import dittocad.kernel.construct.CarriedFace
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Side
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.cutAt
import dittocad.kernel.geometry.seamed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A face beside a moved face, carried along the edges the two share: it keeps the part of its surface it lies on, each
 * corner goes as far as the moved face's edge does there, once, and its far side stays. A file's toolhead writes such a
 * face along a line of its parameters inside its surface, in several edges, with other faces' edges along the same line.
 */
class CarriedFaceTest {
    @Test
    fun aCutKeepsThePartTheFaceLiesOnWhateverEdgesRunAlongTheCut() {
        // The face lies on the half of a patch below its middle line of v; four of its edges along that line lie a hair
        // above it, as a file's edges lie a little off a line of their surface's parameters. Their middles say nothing
        // of the side: the three below it do.
        val patch = flat(Vec2(WIDTH, 2 * DEPTH))
        val edge = (0..COUNT).map { Vec2(it.toDouble() / COUNT, HALF) }
        val below = listOf(Vec2(HALF, 0.0), Vec2(0.0, HALF / 2), Vec2(1.0, HALF / 2))
        val along = (1..ALONG).map { Vec2(it.toDouble() / (ALONG + 1), HALF + HAIR) }
        val (part, side) = assertNotNull(patch.cutAt(edge, below + along, ON_SIDE))
        assertEquals(Side.END_V, side, "the side the face keeps")
        assertEquals(HALF, part.spanV.endInclusive, HAIR, "the part ends at the cut")
        assertEquals(0.0, part.spanV.start, "the part runs on to the face's far side")
    }

    @Test
    fun anEdgeAlongASeamIsReadOnTheSideTheFaceLies() {
        // A tube closed in u, the face on the first half of it: an edge on the seam, found at either end of u, is read
        // at the start, where the face is.
        val tube = tube()
        val edge = listOf(Vec2(0.0, 0.0), Vec2(0.0, HALF), Vec2(1.0, HALF), Vec2(1.0, 1.0))
        val inside = listOf(Vec2(HALF / 2, 0.0), Vec2(HALF, HALF), Vec2(HALF / 2, 1.0))
        assertEquals(edge.map { Vec2(0.0, it.y) }, tube.seamed(edge, inside, ON_SIDE))
        assertEquals(Side.START_U, tube.cutAt(tube.seamed(edge, inside, ON_SIDE), inside, ON_SIDE)?.second)
    }

    @Test
    fun aCornerBetweenTwoEdgesCarriedInTurnGoesOnce() {
        // A flat face whose side y = 1 is two edges, both shared with a flat face beside it that moves up: the side goes
        // up as far as the moved face, its corner between the two edges too, and the far side stays.
        val corners = listOf(Vec3(0.0, DEPTH, 0.0), Vec3(1.0, DEPTH, 0.0), Vec3(2.0, DEPTH, 0.0), Vec3(2.0, 0.0, 0.0), Vec3(0.0, 0.0, 0.0))
        val vertices = corners.map(::Vertex)
        val edges = vertices.indices.map { i -> line(vertices[i], vertices[(i + 1) % vertices.size]) }
        val surface = flat(Vec2(WIDTH, DEPTH))
        val face = Face(surface, true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("carried"))
        val moved = Face(Plane(Frame(Vec3(0.0, DEPTH, 0.0), Vec3.X, Vec3.Y)), true, emptyList(), FaceName("moved"))
        val along = edges.take(2).map { it to moved }
        val carrying = assertNotNull(CarriedFace.of(face, along, Tolerance.DEFAULT, emptyMap()), "the face is carried")
        val offset = OffsetMove({ if (it === moved) MOVE else 0.0 }, Tolerance.DEFAULT)
        val carried = assertNotNull(carrying.carried(offset), "carried along both")
        corners.forEach { p ->
            val went = carried.point(surface.parameters(p)) - p
            val asked = if (p.y == DEPTH) Vec3(0.0, 0.0, MOVE) else Vec3.ZERO
            assertTrue(went.distanceTo(asked) <= MISS, "the corner at $p went $went, asked $asked")
        }
    }

    /** A bicubic patch lying flat at z = 0, over x from 0 to [size].x and y from 0 to [size].y, its parameters 0 to 1. */
    private fun flat(size: Vec2): BSplineSurface = BSplineSurface(
        3,
        3,
        CUBIC,
        CUBIC,
        (0..3).map { i -> (0..3).map { j -> Vec3(size.x * i / 3, size.y * j / 3, 0.0) } },
    )

    /** A square tube closed along u, its seam where u is 0 and 1: four flat sides, the net ending on its first row. */
    private fun tube(): BSplineSurface {
        val round = listOf(Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(-1.0, 0.0, 0.0), Vec3(0.0, -1.0, 0.0), Vec3(1.0, 0.0, 0.0))
        val knotsU = listOf(0.0, 0.0, 0.25, 0.5, 0.75, 1.0, 1.0)
        return BSplineSurface(1, 1, knotsU, listOf(0.0, 0.0, 1.0, 1.0), round.map { listOf(it, it + Vec3.Z) })
    }

    private fun line(from: Vertex, to: Vertex): Edge {
        val chord = to.position - from.position
        return Edge(Line(from.position, chord.normalized()), 0.0, chord.length, from, to)
    }

    private companion object {
        val CUBIC = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        const val WIDTH = 2.0
        const val DEPTH = 1.0
        const val HALF = 0.5
        const val COUNT = 8
        const val ALONG = 4

        /** How far off the cut the edges along it lie, in its parameters: well within how near a line an edge is read on it. */
        const val HAIR = 1e-5

        /** How near a line of a surface's parameters, as a share of their span, an edge along it lies (as a move reads it). */
        const val ON_SIDE = 1e-3
        const val MOVE = 0.05

        /** How far a carried corner may go from where it was asked to: the fit's own resolution. */
        const val MISS = 1e-6
    }
}
