package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A fillet along an arc that runs at each end into a round wall facing back along it, as the rim of a pocket where a
 * hole drilled across the pocket's wall leaves a step, ends on that wall: its cut is carried on past the arc's ends and
 * kept to the step's side of the wall, leaving no end faces meeting the faces beside them at a shallow angle, as a cut
 * ended square there did.
 */
class ArcEndingOnARoundWallTest {
    /** A block with a pocket 3 mm round, and a hole 0.36 mm round across the pocket's wall, ending 0.38 mm above its floor. */
    private fun steppedPocket(): Body {
        val block = Solids.box(Vec3(10.0, 10.0, 4.0), "block", Frame(Vec3(-5.0, -5.0, -1.0), Vec3.X, Vec3.Y)).orThrow()
        val pocket = Solids.cylinder(POCKET, 4.0, "pocket", Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val hole = Solids.cylinder(0.36, 4.0, "hole", Frame(Vec3(3.1, 0.0, STEP), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.subtract(Booleans.subtract(block, pocket).orThrow(), hole).orThrow()
    }

    private fun angleAt(body: Body, edge: Edge): Double {
        val (a, b) = body.facesOn(edge)
        return acos((a.normalAt(edge.midpoint) dot b.normalAt(edge.midpoint)).coerceIn(-1.0, 1.0)) * 180.0 / PI
    }

    @Test
    fun theStepsFilletEndsOnTheHolesWall() {
        val body = steppedPocket()
        val rim = body.edges.single { edge ->
            (edge.curve as? Circle)?.let { abs(it.radius - POCKET) <= 1e-9 && abs(edge.midpoint.z - STEP) <= 1e-9 } == true
        }
        val made = Blends.fillet(body, listOf(rim), 0.5, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        // A cut ended square leaves end faces meeting the faces beside them at about 13 degrees.
        val shallow = made.edges.filter { made.facesOn(it).size == 2 }.map { angleAt(made, it) }.filter { it > 1e-6 && it < 20.0 }
        assertTrue(shallow.isEmpty(), "faces meet at $shallow degrees")
    }

    private companion object {
        const val POCKET = 3.0
        const val STEP = 0.38
    }
}
