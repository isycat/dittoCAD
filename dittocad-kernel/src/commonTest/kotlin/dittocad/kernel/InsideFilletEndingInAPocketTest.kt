package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet of an inside edge that runs out into a round pocket sunk in its wall down to its floor ends at the pocket:
 * the edge in line with it on the pocket's far side, between other pieces of the same two faces, keeps its sharp corner.
 */
class InsideFilletEndingInAPocketTest {
    /** A step 20 mm long with a pocket 3 mm round sunk in the middle of its wall, down to its floor. */
    private fun drilledStep(): Body {
        val block = Solids.box(Vec3(20.0, 20.0, 10.0), "block", Frame(Vec3(-10.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val notch = Solids.box(Vec3(10.0, 20.0, 5.0), "notch", Frame(Vec3(0.0, 0.0, STEP), Vec3.X, Vec3.Y)).orThrow()
        val pocket = Solids.cylinder(POCKET, 6.0, "pocket", Frame(Vec3(-BEHIND, 10.0, STEP), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.subtract(Booleans.subtract(block, notch).orThrow(), pocket).orThrow()
    }

    private fun corner(edge: Edge): Boolean = edge.curve is Line && abs(edge.midpoint.x) <= 1e-9 && abs(edge.midpoint.z - STEP) <= 1e-9

    @Test
    fun theEdgeAcrossThePocketStaysSharp() {
        val body = drilledStep()
        val (near, far) = body.edges.filter(::corner).sortedBy { it.midpoint.y }
        val made = Blends.fillet(body, listOf(near), RADIUS, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(1, made.edges.count { corner(it) && abs(it.midpoint.y - far.midpoint.y) <= 1e-9 })
        // The fillet fills its section along the near edge alone, a little more where it runs on to the pocket's wall.
        val added = MassProperties.of(made).volume - MassProperties.of(body).volume
        val section = RADIUS * RADIUS * (1.0 - PI / 4)
        assertTrue(added > section * (10.0 - POCKET) && added < section * 10.0, "added $added")
    }

    private companion object {
        const val STEP = 5.0
        const val POCKET = 3.0
        const val BEHIND = 0.5
        const val RADIUS = 1.0
    }
}
