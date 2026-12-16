package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SHAFT = 7.5
private const val GROOVE = 6.5
private const val TUBE = 1.5
private const val HALF = 5.0

/**
 * A shaft with a round groove turned in it, its wall above the groove moved out until it touches the groove all round
 * along the outer circle of the groove's tube, as a bearing's bore moved in onto its ball groove. The two touch there
 * and do not cross, so they lie within the tolerance of each other in a band about that circle far wider than the
 * tolerance, and steps towards where they meet stop anywhere in it: the lone corner on the circle between them is
 * taken on the circle itself, and the circle found again passes through it.
 */
class TouchingSeamCornerTest {
    /** The shaft, of radius [SHAFT] below the groove and [upper] above it. */
    private fun shaft(upper: Double): Body {
        val below = sqrt(TUBE * TUBE - (SHAFT - GROOVE) * (SHAFT - GROOVE))
        val above = sqrt(TUBE * TUBE - (upper - GROOVE) * (upper - GROOVE))
        val path = listOf(
            Segment.LineTo(Vec2(SHAFT, -HALF)),
            Segment.LineTo(Vec2(SHAFT, -below)),
            Segment.ArcTo(Vec2(upper, above), Vec2(GROOVE, 0.0), counterclockwise = false),
            Segment.LineTo(Vec2(upper, HALF)),
            Segment.LineTo(Vec2(0.0, HALF)),
            Segment.LineTo(Vec2(0.0, -HALF)),
        )
        val profile = Profile(ProfileLoop.Path(Vec2(0.0, -HALF), path))
        return Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "shaft").orThrow()
    }

    @Test
    fun theWallMovedOntoTheGrooveKeepsItsCornerOnTheCircleTheyTouchAlong() {
        val body = shaft(SHAFT)
        val upper = body.faces.single { it.surface is Cylinder && it.bounds.min.z > 0.0 }.name
        val moved = FaceMoves.moved(body, upper, GROOVE + TUBE - SHAFT, Tolerance.DEFAULT) { true }
        assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the check")
        val touching = moved.edges.filter { edge -> (edge.curve as? Circle)?.let { abs(it.frame.origin.z) <= 1e-9 } == true }
        assertEquals(listOf(GROOVE + TUBE), touching.map { (it.curve as Circle).radius }, "the circle the wall touches the groove along")
        val seam = touching.single()
        listOf(seam.startVertex, seam.endVertex).forEach { corner ->
            val off = seam.curve.point(seam.curve.parameter(corner.position)).distanceTo(corner.position)
            assertTrue(off <= 1e-9, "its corner lies $off off it")
        }
        val expected = MassProperties.of(shaft(GROOVE + TUBE)).volume
        assertEquals(expected, MassProperties.of(moved).volume, expected * 1e-9, "the volume")
    }
}
