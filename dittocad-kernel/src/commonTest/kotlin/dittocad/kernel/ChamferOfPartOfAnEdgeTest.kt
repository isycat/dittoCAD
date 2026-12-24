package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer of one piece of an edge that is drawn in two: it covers that piece and ends in a flat face square to the edge
 * where the other piece starts, which keeps every point of its own and of the faces beside it.
 */
class ChamferOfPartOfAnEdgeTest {
    /** A nut's top cut by a cone whose circle on it is [touch] out: at [FLAT], the edge of each flat and the cone comes in two halves. */
    private fun nut(touch: Double): Body {
        val corner = FLAT / cos(PI / 6)
        val hexagon = (0 until 6).map { Vec2(corner * cos(it * PI / 3), corner * sin(it * PI / 3)) }
        val prism = Solids.extrude(Profile.polygon(hexagon), Frame.WORLD, FLAT, "prism").orThrow()
        val slope = tan(PI / 6)
        val wide = 2 * corner
        val lathed = listOf(Vec2(0.0, -1.0), Vec2(wide, -1.0), Vec2(wide, FLAT - (wide - touch) * slope), Vec2(0.0, FLAT + touch * slope))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val turned = Solids.revolve(Profile.polygon(lathed), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "cone").orThrow()
        return Booleans.intersect(prism, turned).orThrow()
    }

    /** [body] with [edge] drawn in two pieces that meet at its middle. */
    private fun drawnInTwo(body: Body, edge: Edge): Body {
        val middle = Vertex(edge.midpoint)
        val at = (edge.start + edge.end) / 2
        val pieces = listOf(
            Edge(edge.curve, edge.start, at, edge.startVertex, middle),
            Edge(edge.curve, at, edge.end, middle, edge.endVertex),
        )
        val redrawn = { use: Coedge ->
            if (use.edge !== edge) listOf(use) else pieces.map { Coedge(it, use.forward) }.let { if (use.forward) it else it.reversed() }
        }
        val rim = { loop: Loop -> Loop(loop.coedges.flatMap(redrawn)) }
        return Body(body.faces.map { Face(it.surface, it.forward, it.loops.map(rim), it.name) })
    }

    private fun onFlat(body: Body): List<Edge> = body.edges.filter { edge ->
        abs(edge.midpoint.y - FLAT) < NEAR && body.facesOn(edge).any { it.surface is Cone }
    }

    /** Each of the two [pieces] of an edge along x chamfered alone, and both: all is taken from its own side of the split. */
    private fun assertKeepsToItsPiece(body: Body, pieces: List<Edge>, what: String) {
        assertEquals(2, pieces.size, what)
        val ends = pieces.map { setOf(it.startVertex, it.endVertex) }
        val split = ends[0].intersect(ends[1]).single().position
        val taken = (pieces.map(::listOf) + listOf(pieces)).map { picked ->
            val made = Blends.chamfer(body, picked, SIZE, "bevel").orThrow()
            assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty(), what)
            val gone = Booleans.subtract(body, made).orThrow()
            picked.singleOrNull()?.let { piece ->
                val side = if (piece.midpoint.x > split.x) 1.0 else -1.0
                assertTrue(gone.vertices.all { (it.position.x - split.x) * side >= -NEAR }, "$what: nothing goes beside the other piece")
            }
            MassProperties.of(body).volume - MassProperties.of(made).volume
        }
        assertEquals(taken[0], taken[1], taken[0] * ALIKE, "$what: the pieces are alike")
        assertEquals(taken[2], taken[0] + taken[1], taken[2] * ALIKE, "$what: together they take what both picked do")
    }

    @Test
    fun aHalfThatEndsWhereTheTopTouchesIt() {
        val body = nut(FLAT)
        assertKeepsToItsPiece(body, onFlat(body), "a nut whose top touches its flats")
    }

    @Test
    fun aHalfOfACurvedEdgeBetweenTheSameFaces() {
        val whole = nut(FLAT - 1.0)
        val body = drawnInTwo(whole, onFlat(whole).single())
        assertKeepsToItsPiece(body, onFlat(body), "a nut's edge drawn in two")
    }

    @Test
    fun aHalfOfAStraightEdge() {
        val box = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val front = { edge: Edge -> edge.midpoint.let { it.y < NEAR && it.z > 10.0 - NEAR && it.x > 1.0 && it.x < 9.0 } }
        val body = drawnInTwo(box, box.edges.single(front))
        assertKeepsToItsPiece(body, body.edges.filter(front), "a box's edge drawn in two")
    }

    private companion object {
        const val FLAT = 6.5
        const val SIZE = 0.3
        const val NEAR = 1e-6

        /** The share two ways of ending a chamfer on the nut's corners may differ by. */
        const val ALIKE = 2e-4
    }
}
