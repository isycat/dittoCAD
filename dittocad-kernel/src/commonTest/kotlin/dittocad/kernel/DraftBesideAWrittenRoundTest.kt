package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A narrow flat drafted beside a round that a file writes as a spline of two pieces close to a circle of radius 1, meeting the flat at
 * [KINK] and running smoothly out of a wider round: the round runs on round until it meets the drafted flat, and its
 * other end stays.
 */
class DraftBesideAWrittenRoundTest {
    private val corner = Vec2(WIDE, WIDE * tan(KINK))
    private val middle = Vec2(-sin(TURN), 1 - cos(TURN))
    private val before = middle - along(TURN) * (WIDER * tan(TURN / 2))
    private val far = before - along(2 * TURN) * (WIDER * tan(TURN / 2))

    /** The way a round running down to the flat goes where it still has [turn] to go. */
    private fun along(turn: Double) = Vec2(cos(turn), -sin(turn))

    /** A smooth quadratic spline through [points], a piece for each but the ends. */
    private fun written(vararg points: Vec2): Segment {
        val inner = (0..points.size - 2).map { it.toDouble() }
        val knots = listOf(inner.first(), inner.first()) + inner + listOf(inner.last(), inner.last())
        return Segment.CurveTo(points.last(), BSplineCurve(2, knots, points.map { Vec3(it.x, it.y, 0.0) }))
    }

    private fun bar() = Solids.extrude(
        Profile(
            ProfileLoop.Path(
                far,
                listOf(
                    written(far, before, middle),
                    written(middle, middle + along(TURN) * tan(TURN / 4), Vec2(-tan(TURN / 4), 0.0), Vec2(0.0, 0.0)),
                    Segment.LineTo(corner),
                    Segment.LineTo(Vec2(WIDE + HIGH * tan(LEAN + ANGLE), corner.y + HIGH)),
                    Segment.LineTo(Vec2(far.x, corner.y + HIGH)),
                    Segment.LineTo(far),
                ),
            ),
        ),
        Frame.WORLD,
        LONG,
        "bar",
    ).orThrow()

    @Test
    fun theRoundRunsOnToMeetTheDraftedFlat() {
        val bar = bar()
        val pull = Vec3(cos(LEAN + ANGLE), -sin(LEAN + ANGLE), 0.0)
        val made = Shells.draft(bar, setOf(FaceName("bar.side2")), ANGLE, Frame.fromZ(Vec3(corner.x, corner.y, 0.0), pull)).orThrow()
        assertEquals(bar.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet())
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(bar), Tolerance.DEFAULT).map { it.message })
        // The line up from the corner at LEAN meets the circle about (0, 1) at x; what lies under the two was taken.
        val slope = tan(LEAN)
        val down = 1 - corner.y - WIDE * slope
        val square = 1 + slope * slope
        val x = (-slope * down + sqrt(slope * slope * down * down - square * (down * down - 1))) / square
        val round = x - (x * sqrt(1 - x * x) + asin(x)) / 2
        val flat = (WIDE - x) * corner.y + (WIDE - x) * (WIDE - x) * slope / 2
        val taken = MassProperties.of(bar).volume - MassProperties.of(made).volume
        assertEquals((round + flat - WIDE * corner.y / 2) * LONG, taken, WRITTEN * WIDE * LONG)
    }

    private companion object {
        const val WIDE = 0.3
        const val HIGH = 2.0
        const val LONG = 0.5
        const val WIDER = 2.0
        const val TURN = 25 * PI / 180
        const val KINK = 0.1 * PI / 180
        const val LEAN = 17 * PI / 180
        const val ANGLE = PI / 60

        /** How near the spline lies to its circle. */
        const val WRITTEN = 1e-3
    }
}
