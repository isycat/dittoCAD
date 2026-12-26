package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A free-form strip beside a wall at 45 degrees, a side between them shorter than the wall leans, offset by itself. */
class ShortSidedStripTest {
    private fun prism(frame: Frame, height: Double, vararg corners: Vec2): Body =
        Solids.extrude(Profile(ProfileLoop.Path(corners.last(), corners.map { Segment.LineTo(it) })), frame, height, "cut").orThrow()

    /** A block with the free-form end of its top, its end leaning at 45 degrees and the corner between cut off by [SHORT]. */
    private fun block(): Body {
        val from = Vec2(LONG, HIGH)
        val to = Vec2(SPLIT, HIGH)
        val control = listOf(from, (from + to) * 0.5, to).map { Vec3(it.x, it.y, 0.0) }
        val sides = listOf(
            Segment.LineTo(Vec2(LONG, 0.0)),
            Segment.LineTo(from),
            Segment.CurveTo(to, BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), control)),
            Segment.LineTo(Vec2(0.0, HIGH)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        val tall = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
        val whole = Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, 0.0), sides)), tall, DEEP + 2 * HIGH, "block").orThrow()
        val past = DEEP + 3 * HIGH
        val lean = prism(
            Frame(Vec3(-HIGH, 0.0, 0.0), Vec3.Y, Vec3.Z),
            LONG + 2 * HIGH,
            Vec2(-HIGH, DEEP + 2 * HIGH),
            Vec2(2 * HIGH, DEEP - HIGH),
            Vec2(2 * HIGH, past),
            Vec2(-HIGH, past),
        )
        val leg = DEEP + LONG - SHORT
        val corner = prism(
            Frame(Vec3(0.0, -HIGH, 0.0), Vec3.Z, Vec3.X),
            3 * HIGH,
            Vec2(leg, 0.0),
            Vec2(leg + LONG, 0.0),
            Vec2(leg + LONG, 2 * LONG),
            Vec2(leg - 2 * LONG, 2 * LONG),
        )
        return Booleans.subtract(Booleans.subtract(whole, lean).orThrow(), corner).orThrow()
    }

    @Test
    fun theLeaningWallRunsOnPastAShortSide() {
        val body = block()
        val strip = body.faces.single { it.surface is BSplineSurface }
        val made = FaceOffsets.offset(body, strip.name, -IN).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(body.faces.size + 1, made.faces.size, "a wall stands only where the strip ran on smoothly")
        // At each depth the strip is a rectangle the leaning wall lengthens by it, less the cut corner, whose legs it lengthens too.
        val rectangle = (LONG - SPLIT) * (DEEP * IN + IN * IN / 2)
        val corner = ((SHORT + IN).let { it * it * it } - SHORT * SHORT * SHORT) / 6
        assertEquals(corner - rectangle, made.properties.volume - body.properties.volume, 1e-6)
    }

    private companion object {
        const val LONG = 10.0
        const val SPLIT = 6.0
        const val HIGH = 4.0
        const val DEEP = 12.0
        const val SHORT = 0.05
        const val IN = 0.5
    }
}
