package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test

/**
 * Report 405, NIST CTC-04's pocket rim in the kernel comparison: an arc runs on into a line beside it only as
 * nearly as a file writes them, a few hundred-millionths of a radian off. The tangent chain takes them together at its
 * bound, a sine of a millionth, and the corner of the two fillets read them as meeting at an angle, at a ten-billionth:
 * it cut a mitre between them and failed ("two blends' seam leaves their corner"). The corner now reads them as the
 * chain does, and the fillet round the rim is made as on an outline whose arc and line meet exactly.
 */
class NearTangentChainTest {
    /** A block 20 high whose outline turns a corner of radius 10 into a side [off] millimetres out of square over 100. */
    private fun block(off: Double): Body {
        val outline = listOf(
            Segment.LineTo(Vec2(100.0, 0.0)),
            Segment.ArcTo(Vec2(110.0, 10.0), Vec2(100.0, 10.0), true),
            Segment.LineTo(Vec2(110.0 + off, 110.0)),
            Segment.LineTo(Vec2(0.0, 110.0)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline)), Frame.WORLD, 20.0, "block").orThrow()
    }

    /** The outline's first edge on top: the one along y = 0. */
    private fun front(body: Body) = body.edges.filter { edge ->
        edge.curve is Line && abs(edge.midpoint.z - 20.0) < 1e-9 && abs(edge.midpoint.y) < 1e-9
    }

    @Test
    fun aFilletRoundAnArcIntoANearlyTangentSideIsMade() {
        val written = block(OFF)
        val exact = block(0.0)
        val made = checkedProperties(Blends.fillet(written, front(written), 1.0, "f", chain = true).orThrow()).volume
        val wanted = checkedProperties(Blends.fillet(exact, front(exact), 1.0, "f", chain = true).orThrow()).volume
        assertNear(wanted, made, 1e-7, "the rim's fillet, side out of square or not:")
    }

    private companion object {
        /** How far out of square the side runs over its 100 mm: 8e-8 radians, as a file may write it. */
        const val OFF = 8e-6
    }
}
