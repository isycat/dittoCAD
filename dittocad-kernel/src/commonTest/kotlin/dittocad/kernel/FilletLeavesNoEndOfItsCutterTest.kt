package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet of a boss's rim, and of its foot, where a taller round post stands on the rim: the edge ends on the post's
 * wall at both ends. The fillet runs on to the wall and the wall cuts it off, so the only new face is the fillet's.
 * The cutter was cut off by flat walls alone: at a round one it stopped square at each end of the edge, and its flat
 * ends were left as faces with a sliver of the boss between each and the post.
 */
class FilletLeavesNoEndOfItsCutterTest {
    /** A plate with a boss 5 mm round and 3 high, and a post 2 mm round and 6 high standing on the boss's rim. */
    private fun posted(): Body {
        val plate = Solids.box(Vec3(20.0, 20.0, 2.0), "plate").orThrow()
        val boss = Solids.cylinder(BOSS, 3.0, "boss", Frame(Vec3(10.0, 10.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val post = Solids.cylinder(2.0, 6.0, "post", Frame(Vec3(10.0 + BOSS - 0.5, 10.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.union(Booleans.union(plate, boss).orThrow(), post).orThrow()
    }

    private fun rimAt(body: Body, height: Double) = body.edges.single { edge ->
        (edge.curve as? Circle)?.let { abs(it.radius - BOSS) <= 1e-9 && abs(it.frame.origin.z - height) <= 1e-9 } == true
    }

    @Test
    fun theRimsFilletIsCutOffByThePost() {
        val body = posted()
        val made = Blends.filletMade(body, listOf(rimAt(body, 5.0)), RADIUS, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(body.faces.size + 1, made.faces.size)
        assertEquals(TAKEN, MassProperties.of(body).volume - MassProperties.of(made).volume, TAKEN / 1000)
    }

    @Test
    fun theFootsFilletIsCutOffByThePost() {
        val body = posted()
        val made = Blends.filletMade(body, listOf(rimAt(body, 2.0)), RADIUS, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(body.faces.size + 1, made.faces.size)
        assertEquals(ADDED, MassProperties.of(made).volume - MassProperties.of(body).volume, ADDED / 1000)
    }

    private companion object {
        const val BOSS = 5.0
        const val RADIUS = 0.5

        // What the fillets take and add, worked out apart from this kernel.
        const val TAKEN = 1.42708
        const val ADDED = 1.50426
    }
}
