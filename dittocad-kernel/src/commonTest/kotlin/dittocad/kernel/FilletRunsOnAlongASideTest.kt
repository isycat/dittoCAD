package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A fillet of the edge under a hollow hump on a slab, whose line is the slab's own edge past the hump: no face of the part
 * ends it where the edge given does, so its one face runs on along the slab's side to the slab's own ends.
 */
class FilletRunsOnAlongASideTest {
    private fun humped(): Body {
        val slab = Solids.box(Vec3(WIDE, LONG, HIGH), "slab").orThrow()
        val hump = Solids.box(Vec3(WIDE, 10.0, 8.0), "hump", Frame(Vec3(0.0, 15.0, HIGH), Vec3.X, Vec3.Y)).orThrow()
        val axis = Vec3(WIDE + 3.42, 0.0, HIGH + sqrt(HOLLOW * HOLLOW - 3.42 * 3.42))
        val hollow = Solids.cylinder(HOLLOW, LONG, "hollow", Frame(axis, Vec3.Z, Vec3.X)).orThrow()
        return Booleans.union(slab, Booleans.subtract(hump, hollow).orThrow()).orThrow()
    }

    @Test
    fun theRoundRunsOnToTheSlabsEnds() {
        val body = humped()
        val edge = body.edges.single { it.midpoint.distanceTo(Vec3(WIDE, LONG / 2, HIGH)) <= 1e-6 }
        assertEquals(10.0, abs(edge.startVertex.position.y - edge.endVertex.position.y), 1e-6)
        val made = Blends.filletMade(body, listOf(edge), RADIUS, "round").orThrow()
        assertEquals(1, made.faces.size - body.faces.size, "no face but the round's own")
        assertEquals(TAKEN, MassProperties.of(body).volume - MassProperties.of(made).volume, TAKEN / 1000)
    }

    private companion object {
        const val WIDE = 10.0
        const val LONG = 40.0
        const val HIGH = 22.0
        const val HOLLOW = 18.0
        const val RADIUS = 0.5

        // What lies outside the ball's cylinder: 0.032549 mm² of section under the hump, 10 mm long, and 0.025691 mm² beside it, 30 mm long.
        const val TAKEN = 1.09623
    }
}
