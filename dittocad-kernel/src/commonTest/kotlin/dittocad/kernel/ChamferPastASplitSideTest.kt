package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A screw's hexagonal socket over a drill's point, each edge between a wall and the point in two fitted halves, as a
 * file writes them. A bevel along the foot of one wall reaches past the middle of the walls beside it, onto the second
 * half of their feet, and further past the edge's own end than a quarter of its length.
 */
class ChamferPastASplitSideTest {
    @Test
    fun aBevelInASocketEndsOnTheWallsBesideIt() {
        val body = socket()
        val foot = body.edges.filter { edge -> edge.onPoint(body) && edge.midpoint.y > ACROSS - 1e-6 }
        assertEquals(2, foot.size)
        val made = Blends.chamfer(body, foot, SIZE, "bevel").orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        val bevel = made.faces.filter { it.surface is Ruled }
        assertEquals(2, bevel.size)
        assertEquals(bevel[0].measure.area, bevel[1].measure.area, 1e-6)
        assertEquals(FILLED, made.properties.volume - body.properties.volume, 2e-5)
    }

    private fun Edge.onPoint(body: Body) = body.facesOn(this).any { it.surface is Cone }

    private fun socket(): Body {
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
        val hexagon = Solids.extrude(Profile.regularPolygon(2 * ACROSS / sqrt(3.0), 6), frame, 2 * DEEP, "hexagon").orThrow()
        val rise = tan(PI / 6) * WIDE
        val over = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(WIDE, rise), Vec2(WIDE, 2 * DEEP), Vec2(0.0, 2 * DEEP)))
        val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val drilled = Solids.revolve(over, upright, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "drilled").orThrow()
        val head = Solids.extrude(Profile.circle(WIDE), Frame(Vec3(0.0, 0.0, -DEEP), Vec3.X, Vec3.Y), 2 * DEEP, "head").orThrow()
        val whole = Booleans.subtract(head, Booleans.intersect(hexagon, drilled).orThrow()).orThrow()
        val halved = whole.edges.filter { it.onPoint(whole) }.fold(whole) { body, edge -> body.splitAt(edge, listOf(0.5)) }
        return halved.fitted { it.onPoint(halved) }
    }

    /** This body with each of its edges that is [fitted] drawn as a spline. */
    private fun Body.fitted(fitted: (Edge) -> Boolean): Body {
        val drawn = edges.filter(fitted).associateWith { edge ->
            val curve = edge.curve.asCubic(edge.start, edge.end, 1e-8)
            Edge(curve, curve.from, curve.to, edge.startVertex, edge.endVertex)
        }
        return Body(
            faces.map { face ->
                face.withLoops(face.loops.map { loop -> Loop(loop.coedges.map { Coedge(drawn[it.edge] ?: it.edge, it.forward) }) })
            },
        )
    }

    private companion object {
        const val ACROSS = 0.75
        const val DEEP = 1.5
        const val WIDE = 1.25
        const val SIZE = 0.5

        // The sections square to the exact hyperbola, summed on past its ends up to the walls beside it.
        const val FILLED = 0.12574
    }
}
