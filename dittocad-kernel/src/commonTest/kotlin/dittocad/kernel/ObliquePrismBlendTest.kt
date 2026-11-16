package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 405, NIST CTC-02's base: a rounded outline whose walls lean out a little both ways, cut flat. Each corner is a
 * round cylinder tilted along the corner's diagonal, so it meets the flat bottom in an ellipse, and the seam where it
 * runs on into a wall leans along the bottom edge as well as away from it. A fillet of a straight bottom edge alone
 * ends on the corner it runs on into, as it did before tangent chains; with its chain it goes round the whole bottom,
 * the balls of the straight and the elliptic stretches meeting where the contact on the wall crosses the seam.
 */
class ObliquePrismBlendTest {
    /** A 40 by 30 outline rounded 5 at its corners, swept up along [lean] and cut at z = 0 and z = 20. */
    private fun base(): Body {
        val lean = Vec3(TILT, TILT, 1.0).normalized()
        val across = (Vec3.X - lean * (Vec3.X dot lean)).normalized()
        val frame = Frame(Vec3(0.0, 0.0, -10.0), across, lean cross across)
        val (w, h, r) = Triple(20.0, 15.0, 5.0)
        val path = listOf(
            Segment.LineTo(Vec2(w - r, -h)),
            Segment.ArcTo(Vec2(w, -h + r), Vec2(w - r, -h + r), true),
            Segment.LineTo(Vec2(w, h - r)),
            Segment.ArcTo(Vec2(w - r, h), Vec2(w - r, h - r), true),
            Segment.LineTo(Vec2(-w + r, h)),
            Segment.ArcTo(Vec2(-w, h - r), Vec2(-w + r, h - r), true),
            Segment.LineTo(Vec2(-w, -h + r)),
            Segment.ArcTo(Vec2(-w + r, -h), Vec2(-w + r, -h + r), true),
        )
        val swept = Solids.extrude(Profile(ProfileLoop.Path(Vec2(-w + r, -h), path)), frame, 40.0, "base").orThrow()
        return Booleans.intersect(swept, box(80.0, 80.0, 20.0, Vec3(-40.0, -40.0, 0.0), "cut")).orThrow()
    }

    private fun bottomEdges(body: Body): List<Edge> = body.edges.filter { edge ->
        abs(edge.midpoint.z) < 1e-9 && abs(edge.startVertex.position.z) < 1e-9 && abs(edge.endVertex.position.z) < 1e-9
    }

    @Test
    fun aBottomEdgeFilletedAloneOrWithItsChainIsBuilt() {
        val body = base()
        val bottom = bottomEdges(body)
        assertEquals(4, bottom.count { it.curve is Line }, "four straight bottom edges")
        assertEquals(4, bottom.count { it.curve is Ellipse }, "and four ellipses where the tilted corners meet the bottom")
        val front = bottom.filter { it.curve is Line }.minBy { it.midpoint.y }
        val before = checkedProperties(body).volume
        val alone = checkedProperties(Blends.fillet(body, listOf(front), 0.5, "f").orThrow()).volume
        val chained = checkedProperties(Blends.fillet(body, listOf(front), 0.5, "f", chain = true).orThrow()).volume
        val every = checkedProperties(Blends.fillet(body, bottom, 0.5, "f").orThrow()).volume
        assertTrue(alone < before && chained < alone, "the chain takes more than the edge alone: $before, $alone, $chained")
        assertNear(every, chained, 1e-9, "the chain is the whole bottom:")
    }

    private companion object {
        const val TILT = 0.0349
    }
}
