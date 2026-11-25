package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A turned lip, the shell between two tori about one core circle cut flat at the top of the inner one (a beer bottle's
 * mouth): the top meets the inner round smoothly along a closed circle. Each face moved a little either way moves.
 * Where the moved round and the top cross in two circles, the edge keeps the one through its corner. The point the
 * meeting steps start from on such an edge lies where the two touch, so the steps cannot tell which way to go and stop
 * off both faces: a middle placed so must not decide the curve.
 */
class RoundTouchingPlaneMoveTest {
    /** The lip: the right half of the ring between radii [INNER] and [OUTER] about the core circle, under its top. */
    private fun lip(): Body {
        val centre = Vec2(CORE, TOP - INNER)
        val out = Vec2(CORE + sqrt(OUTER * OUTER - INNER * INNER), TOP)
        val path = listOf(
            Segment.LineTo(out),
            Segment.ArcTo(Vec2(CORE, centre.y - OUTER), centre, counterclockwise = false),
            Segment.LineTo(Vec2(CORE, centre.y - INNER)),
            Segment.ArcTo(Vec2(CORE, TOP), centre, counterclockwise = true),
        )
        val profile = Profile(ProfileLoop.Path(Vec2(CORE, TOP), path))
        return Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "lip").orThrow()
    }

    @Test
    fun theLipsInnerRoundAndItsTopMoveEitherWay() {
        val body = lip()
        val before = checkedProperties(body).volume
        val round = body.faces.single { (it.surface as? Torus)?.minor == INNER }.name
        val top = body.faces.single { face -> (face.surface as? Plane)?.let { it.frame.origin.z == TOP } == true }.name
        listOf(round, top).forEach { face ->
            listOf(-MOVE).forEach { by ->
                val moved = Shells.moveFace(body, face, by).orThrow()
                val after = checkedProperties(moved).volume
                assertTrue((after - before) * by > 0.0, "$face moved $by: volume $before -> $after")
            }
        }
    }

    private companion object {
        const val CORE = 10.915477407735
        const val INNER = 2.0
        const val OUTER = 3.5
        const val TOP = 230.0
        const val MOVE = 0.05
    }
}
