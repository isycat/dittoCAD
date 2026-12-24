package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.RingRounds
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A pocket in a can's top that runs out just inside the fillet round the rim: it cuts the fillet's upper side and never
 * reaches its lower one. Without the fillet the top runs on under the pocket's end, whole round the rim.
 */
class CutTouchingRingTest {
    private val pocket = Solids.box(Vec3(END, 2 * HALF, DEPTH), "pocket", Frame(Vec3(0.0, -HALF, HEIGHT - DEPTH), Vec3.X, Vec3.Y)).orThrow()
    private val can = Solids.cylinder(RADIUS, HEIGHT, "can").orThrow()

    private fun pocketed(body: Body): Body = Booleans.subtract(body, pocket).orThrow()

    private val rounded: Body = run {
        val rim = can.edges.single { it.isClosed && it.midpoint.z == HEIGHT }
        pocketed(Blends.fillet(can, listOf(rim), ROUND, "round").orThrow())
    }

    private fun rounds(body: Body): Set<FaceName> = body.faces.filter { it.surface is Torus }.mapTo(LinkedHashSet()) { it.name }

    @Test
    fun aFilletRingAPocketOnlyTouchesComesOffWhole() {
        val rings = Rounds.of(rounded).filter { it.face in rounds(rounded) }
        val sharp = assertNotNull(RingRounds.removed(rounded, rounds(rounded), rings, Tolerance.DEFAULT), "the ring is closed over")
        assertTrue(rounds(sharp).isEmpty(), "the fillet is gone")
        assertEquals(checkedProperties(pocketed(can)).volume, checkedProperties(sharp).volume, 1e-6)
        val top = sharp.faces.single { face -> face.normalAt(face.edges.first().midpoint).z == 1.0 && face.bounds.min.z == HEIGHT }
        assertEquals(2, top.loops.size, "the top holds the rim and the pocket's outline")
        assertEquals(1, top.loops.minOf { it.coedges.size }, "the rim is whole")
    }

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 10.0
        const val ROUND = 1.0

        // The pocket's end lies past where the fillet begins, at RADIUS - ROUND, and short of where it ends.
        const val END = 9.05
        const val HALF = 0.5
        const val DEPTH = 2.0
    }
}
