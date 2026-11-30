package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.lessTouching
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A file places its parts no closer than its writer made each: a set screw seated in a ball's hole, the ball's face
 * round the hole dipping into it by less than the file's accuracy, shares a sliver with the ball there. What that
 * accuracy takes for touching touches: the sliver is no collision (an RC buggy's stabiliser balls and their set screws).
 */
class SeatedWithinFitTest {
    @Test
    fun aSliverThinnerThanTheFitIsWhereTheyTouch() {
        val (ring, cap) = seated(LOW)
        val shared = shared(ring, cap)
        assertFalse(shared.isEmpty, "at the model's resolution the ring rises into the cap")
        assertFalse(shared.lessTouching(ring, cap).isEmpty, "by more than that resolution: they overlap")
        assertTrue(shared.lessTouching(ring, cap, FILE).isEmpty, "by less than the file's accuracy: they touch")
    }

    @Test
    fun aSliverThickerThanTheFitIsShared() {
        val (ring, cap) = seated(HIGH)
        assertFalse(shared(ring, cap).lessTouching(ring, cap, FILE).isEmpty, "by more than the fit somewhere: they overlap")
    }

    /**
     * A ring, its top a B-spline turned about its axis, [rise] below a cap's floor at its edges and [rise] above it
     * midway: it meets the floor in two circles, and what the two share is a lens between the ring's top and the floor.
     */
    private fun seated(rise: Double): Pair<Body, Body> {
        val crest = rise * CREST
        val top = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(Vec3(-rise, RIM, 0.0), Vec3(crest, RIM * 2 / 3, 0.0), Vec3(crest, RIM / 3, 0.0), Vec3(-rise, BORE, 0.0)),
        )
        val section = Profile(
            ProfileLoop.Path(
                Vec2(-DEPTH, BORE),
                listOf(
                    Segment.LineTo(Vec2(-DEPTH, RIM)),
                    Segment.LineTo(Vec2(-rise, RIM)),
                    Segment.CurveTo(Vec2(-rise, BORE), top),
                    Segment.LineTo(Vec2(-DEPTH, BORE)),
                ),
            ),
        )
        val ring = Solids.revolve(
            section,
            Frame(Vec3.ZERO, Vec3.Z, Vec3.X),
            Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)),
            2 * PI,
            "ring",
        ).orThrow()
        val cap = Solids.box(Vec3(4 * RIM, 4 * RIM, DEPTH), "cap", Frame(Vec3(-2 * RIM, -2 * RIM, 0.0), Vec3.X, Vec3.Y)).orThrow()
        return ring to cap
    }

    /** What [a] and [b] share at the model's resolution, as a file's B-splines met at the file's accuracy leave it. */
    private fun shared(a: Body, b: Body): Body = when (val met = Booleans.intersect(a, b)) {
        is Outcome.Done -> met.value
        is Outcome.Failed -> fail("refused: ${met.failure}")
    }

    private companion object {
        const val RIM = 5.0
        const val DEPTH = 1.0
        const val BORE = 1.0

        /** How far the B-spline's inner points stand above the floor for its middle to rise to [LOW] or [HIGH] there. */
        const val CREST = 5.0 / 3.0

        /** How far the ring rises past the floor, less than the file's accuracy, and more. */
        const val LOW = 4e-4
        const val HIGH = 2e-3

        /** A file's accuracy, its parts placed half a micron apart. */
        val FILE = Tolerance.DEFAULT.copy(linear = 5e-4, angular = 5e-7)
    }
}
