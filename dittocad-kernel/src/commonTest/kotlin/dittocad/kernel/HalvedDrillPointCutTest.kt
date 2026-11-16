package dittocad.kernel

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val BOX = 60.0

/**
 * A blind hole's drill point halved along its axis, as a file writes it, and cut again by a plane through its axis, as
 * a NIST part (CTC-04) cut by a copy of itself moved is: the new cut leaves the cone's apex, where the half's two edges
 * meet, between them. The cone has no tangent plane at its apex, and the ways out of it were told apart by an angle in
 * that plane, all alike: the half's boundary walked off the wrong way, and "a split face's boundary does not close"
 * (report 405). They are told apart by their angle round the axis.
 */
class HalvedDrillPointCutTest {
    /** The half-space on the side [angle] turns the y axis to, about the z axis through the hole. */
    private fun halfAt(angle: Double): Body {
        val across = Vec3(-sin(angle), cos(angle), 0.0)
        return Solids.box(Vec3(BOX, BOX, BOX), "half", Frame(Vec3(0.0, 0.0, -50.0) - across * (BOX / 2), across, Vec3.Z)).orThrow()
    }

    private val halved: Body = run {
        val drill = Solids.revolve(
            Profile.polygon(listOf(Vec2(0.0, -3.03), Vec2(5.05, 0.0), Vec2(5.05, 30.0), Vec2(0.0, 30.0))),
            Frame(Vec3(0.0, 0.0, -30.0), Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "drill",
        ).orThrow()
        val block = Solids.box(Vec3(40.0, 40.0, 40.0), "block", Frame(Vec3(-20.0, -20.0, -40.0), Vec3.X, Vec3.Y)).orThrow()
        Booleans.intersect(Booleans.subtract(block, drill).orThrow(), halfAt(PI / 2)).orThrow()
    }

    @Test
    fun theHalfIsCutThroughItsApexAtAnyAngle() {
        val whole = halved.properties.volume
        for (angle in listOf(0.3, 1.0, 2.0, -0.4)) {
            val tool = halfAt(angle)
            val (union, cut, shared) = BooleanKind.entries.map { kind ->
                Booleans.apply(kind, halved, tool).let { assertIs<Outcome.Done<Body>>(it, "at $angle, $kind: $it") }.value.properties.volume
            }
            assertTrue(
                abs(cut + shared - whole) <= whole * 1e-9,
                "at $angle the cut and what it shares hold the half: $cut + $shared, $whole",
            )
            assertTrue(abs(union - (whole + tool.properties.volume - shared)) <= union * 1e-9, "at $angle together: $union")
        }
    }
}
