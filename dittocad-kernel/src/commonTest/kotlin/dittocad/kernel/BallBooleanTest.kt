package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A ball turned from a half disc has three faces of one sphere, two caps round the axis and the band between, each
 * with the sphere turned to keep its poles off the face. A Boolean leaves them three: merged into one face they would
 * hold a pole, so every cut that left a hole in one failed with "a hole of a split face lies in no region".
 */
class BallBooleanTest {
    private val radius = 5.0

    private val ball: Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, -radius),
                listOf(Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -radius))),
            ),
        ),
        Frame.WORLD,
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "ball",
    ).orThrow()

    private val whole = 4.0 / 3 * PI * radius * radius * radius

    private fun meshVolume(body: Body): Double = Tessellator(chordTolerance = CHORD).mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    /** Cut, kept and added agree with each other and with [inside], the tool's share of the ball where it is known. */
    private fun assertBooleans(what: String, tool: Body, toolVolume: Double, inside: Double? = null) {
        val cut = Booleans.subtract(ball, tool).orThrow()
        val kept = checkedProperties(Booleans.intersect(ball, tool).orThrow()).volume
        val remaining = checkedProperties(cut)
        val left = remaining.volume
        inside?.let { assertNear(it, kept, what = "$what, kept") }
        assertNear(whole, left + kept, what = "$what, cut and kept")
        assertNear(whole + toolVolume - kept, checkedProperties(Booleans.union(ball, tool).orThrow()).volume, what = "$what, added")
        // A mesh within the chord tolerance of every face encloses the volume to within that times the area.
        val mesh = meshVolume(cut)
        assertTrue(abs(mesh - left) <= remaining.area * CHORD, "$what, the cut's mesh encloses $mesh against $left")
    }

    @Test
    fun aBoxIntoOneSideOfTheBallLeavesAHoleInTheBandOrACap() {
        // Along x into the band where its parameters wrap, along z into the band away from there, along y into a cap.
        assertBooleans("into the band's seam", box(10.0, 4.0, 4.0, Vec3(1.0, -2.0, -2.0)), 160.0)
        assertBooleans("into the band", box(4.0, 4.0, 10.0, Vec3(-2.0, -2.0, 1.0)), 160.0)
        assertBooleans("into a cap", box(4.0, 10.0, 4.0, Vec3(-2.0, -11.0, -2.0)), 160.0)
    }

    @Test
    fun aBoxThroughOrAcrossTheBallSplitsItsFaces() {
        assertBooleans("through both caps", box(4.0, 20.0, 4.0, Vec3(-2.0, -10.0, -2.0)), 320.0)
        assertBooleans("across a cap's rim", box(4.0, 4.0, 10.0, Vec3(-2.0, 2.0, 1.0)), 160.0)
        assertBooleans("half the ball", box(20.0, 20.0, 20.0, Vec3(0.0, -10.0, -10.0)), 8000.0, inside = whole / 2)
        // A cap of height 4: π h² (3 r − h) / 3.
        assertBooleans("a cap of the ball", box(20.0, 20.0, 20.0, Vec3(1.0, -10.0, -10.0)), 8000.0, inside = PI * 16.0 * 11.0 / 3)
    }

    private companion object {
        const val CHORD = 0.001
    }
}
