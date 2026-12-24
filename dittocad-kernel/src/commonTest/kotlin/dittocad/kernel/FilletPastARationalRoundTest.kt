package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The foot of a turned pin, rounded all about by a rational B-spline that ends smoothly on the flat bottom, sawn off square: a
 * fillet of a sawn side and that round has nothing to end on where the round stops, nearer the next side than the ball is wide.
 */
class FilletPastARationalRoundTest {
    private fun sawnFoot(): Body {
        val centre = Vec3(FLAT, ROUND, 0.0)
        val rise = -PI / 12
        val top = Vec2(FLAT + ROUND * cos(rise), ROUND + ROUND * sin(rise))
        val outline = listOf(
            Segment.LineTo(Vec2(FLAT, 0.0)),
            Segment.CurveTo(top, conicArc(centre, Vec3.X * ROUND, Vec3.Y * ROUND, -PI / 2, rise)),
            Segment.LineTo(Vec2(top.x, ROUND)),
            Segment.LineTo(Vec2(0.0, ROUND)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val profile = Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline))
        val pin = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "pin").orThrow()
        val size = Vec3(FAR - NEAR, DEEP, ROUND * 2)
        val kept = Solids.box(size, "saw", Frame(Vec3(NEAR, SIDE, -ROUND / 2), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.intersect(pin, kept).orThrow()
    }

    /** The edge between the sawn side facing the axis and the round. */
    private fun Body.roundedSide(): Edge = edges.filter { edge -> facesOn(edge).any { it.surface is BSplineSurface } }
        .single { edge -> listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { abs(it.y - SIDE) <= 1e-9 } }

    @Test
    fun theFilletRunsOnPastTheRoundsBorder() {
        val body = sawnFoot()
        val made = Blends.filletMade(body, listOf(body.roundedSide()), RADIUS, "fillet").orThrow()
        val round = made.faces.single { it.name.value.startsWith("fillet") }
        assertEquals(1, made.shells.size, "the bottom's corner comes loose and goes")
        assertEquals(body.faces.size, made.faces.size, "the round's face for the bottom's")
        assertEquals(AREA, abs(round.measure.area), AREA / 1000)
        assertEquals(TAKEN, MassProperties.of(body).volume - MassProperties.of(made).volume, TAKEN / 1000)
    }

    private companion object {
        const val FLAT = 0.73102621
        const val ROUND = 1.27
        const val NEAR = 0.2631
        const val FAR = 1.0946
        const val SIDE = 0.2376
        const val DEEP = 0.9844
        const val RADIUS = 0.5

        // Of the same fillet in a file this foot was measured in, made by another system: 0.773 mm² and 0.060 mm³.
        const val AREA = 0.77326
        const val TAKEN = 0.060318
    }
}
