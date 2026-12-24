package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The end of a round bar with a slanted ring round a flat one, both narrower than the chamfer of the edge between them:
 * the chamfer replaces both, running from the bar's side to the hole or the pin inside the flat ring, as the same bar
 * turned with that slope from the start.
 */
class ChamferOverBothRingsTest {
    @Test
    fun theChamferRunsFromTheHoleToTheBarsSide() = assertReplacesBoth(inner = 0.0)

    @Test
    fun theChamferRunsFromThePinToTheBarsSide() = assertReplacesBoth(inner = PIN)

    /** The bar with a hole down its middle, or, [inner] above 0, a pin that high standing on its end, chamfered. */
    private fun assertReplacesBoth(inner: Double) {
        val body = bar(inner, listOf(Vec2(HOLE, 0.0), Vec2(EDGE, 0.0), Vec2(SIDE, EDGE - SIDE)))
        val chamfered = Blends.chamfer(body, listOf(ridge(body)), DISTANCE, name = "c").orThrow()
        // The chamfer's line through its contacts: the distance in along the flat ring, and the same down the slope.
        val down = DISTANCE / sqrt(2.0)
        val slope = { r: Double -> -(r - (EDGE - DISTANCE)) * down / (DISTANCE + down) }
        val turned = bar(inner, listOf(Vec2(HOLE, slope(HOLE)), Vec2(SIDE, slope(SIDE))))
        assertEquals(emptyList(), BodyCheck.findings(chamfered).map { it.message }, "the check")
        assertEquals(turned.faces.size, chamfered.faces.size, "the faces")
        assertNear(turned.properties.volume, chamfered.properties.volume, 1e-9, "beside the bar turned with the slope:")
    }

    private fun ridge(body: Body): Edge = body.edges.single { edge ->
        abs(edge.midpoint.z) < 1e-9 && (edge.curve as? Circle)?.radius?.let { abs(it - EDGE) < 1e-9 } == true
    }

    /** The bar whose end is drawn by [end], as distance from the axis and height, from the hole or pin out to its side. */
    private fun bar(inner: Double, end: List<Vec2>): Body {
        val foot = listOf(Vec2(SIDE, -LENGTH))
        val middle = if (inner > 0.0) listOf(Vec2(0.0, -LENGTH), Vec2(0.0, inner), Vec2(HOLE, inner)) else listOf(Vec2(HOLE, -LENGTH))
        val outline = end + foot + middle
        val loop = ProfileLoop.Path(outline.first(), (outline.drop(1) + outline.first()).map { Segment.LineTo(it) })
        return Solids.revolve(Profile(loop), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "b").orThrow()
    }

    private companion object {
        const val HOLE = 0.815
        const val EDGE = 1.0
        const val SIDE = 1.2
        const val LENGTH = 5.0
        const val PIN = 2.0
        const val DISTANCE = 0.5
    }
}
