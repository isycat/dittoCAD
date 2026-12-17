package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A fillet whose two faces both run on smoothly past its edge's ends, while its edge runs on into one not blended, stops
 * square to its edge in a flat face across its section. A slot's round end, its floor running on into a ramp where the
 * slot's straight walls begin: the round end's wall runs on into the straight walls, the floor into the ramp, and the
 * foot of the round end, filleted, ends where the ramp and the straight walls begin. The fillet's end was cut by the
 * faces beyond, which only touch its own, and came out invalid.
 */
class RunOnStopTest {
    /** A block with a slot 2 [END] wide, its end round, its floor at height 0 rising past the round end in a ramp. */
    private fun slot(): Body {
        val block = box(20.0, 20.0, DEPTH + 5.0, at = Vec3(-10.0, -10.0, -5.0))
        val plan = Booleans.union(
            box(2 * END, 10.0, 10.0, at = Vec3(-END, 0.0, -1.0)),
            cylinder(END, 10.0, Frame.WORLD.copy(origin = Vec3(0.0, 0.0, -1.0))),
        ).orThrow()
        val ramp = cylinder(RAMP, 20.0, Frame(Vec3(-10.0, 0.0, RAMP), Vec3.Y, Vec3.Z))
        val above = Booleans.union(box(20.0, 10.0, DEPTH + 1.0, at = Vec3(-10.0, -10.0, 0.0)), ramp).orThrow()
        return Booleans.subtract(block, Booleans.intersect(plan, above).orThrow()).orThrow()
    }

    @Test
    fun theRoundEndsFootFilletStopsSquareWhereTheRampAndStraightWallsBegin() {
        val body = slot()
        val foot = body.edges.single { edge ->
            (edge.curve as? Circle)?.let { abs(it.radius - END) <= 1e-9 && abs(edge.midpoint.z) <= 1e-9 } == true
        }
        val made = Blends.fillet(body, listOf(foot), SIZE, "foot").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        // The fillet's section, a corner less a quarter disc, turned half round the slot's axis about its centroid.
        val section = SIZE * SIZE * (1 - PI / 4)
        val centroid = SIZE * (10 - 3 * PI) / (12 - 3 * PI)
        assertNear(section * (END - centroid) * PI, checkedProperties(made).volume - checkedProperties(body).volume, 1e-6)
    }

    private companion object {
        const val END = 2.0
        const val RAMP = 5.0
        const val DEPTH = 2.0
        const val SIZE = 0.5
    }
}
