package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block standing against a taller plate, its top rounded all round: the top meets the plate's wall in concave edges
 * and the block's own sides in convex ones. The concave fillets are made first, and the convex ones carried on round
 * them: along the block's far side the convex fillet runs on smoothly into the arc the concave fillet leaves there.
 * That arc's section was turned the whole way round, so its ring lay along the straight fillet's cylinder, touching it
 * round a circle and crossing it beside: a curve searched for cell by cell, 200,000 of them, before the cut gave up
 * and the convex fillets were made first instead. The ring now ends where the arc runs on into the line, whose own
 * cutter takes over there, as an arc between two lines does at both ends.
 */
class LedgeCornerFilletTest {
    @Test
    fun aConvexFilletCarriedRoundAConcaveOnesEndIsCutWithNoSearch() {
        val plate = Solids.box(Vec3(109.0, 40.0, 73.0), "plate").orThrow()
        val block = Solids.box(Vec3(40.0, 40.0, 29.0), "block", Frame(Vec3(108.5, -6.5, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val body = Booleans.union(plate, block).orThrow()
        val top = body.faces.single { it.name.value == "block.top" }
        val cells = TracingWork.cells
        val filleted = Blends.fillet(body, top.edges, RADIUS, "f").orThrow()
        val searched = TracingWork.cells - cells
        assertTrue(searched <= CELLS, "$searched cells searched")
        assertEquals(emptyList(), BodyCheck.findings(filleted).map { it.message }, "the check")
        val rounds = filleted.faces.filter { it.name.value.startsWith("f[") && it.surface is Torus }
        assertTrue(rounds.isNotEmpty(), "the convex fillet's round where it runs on round the concave one's end")
        assertTrue(filleted.properties.volume < body.properties.volume, "the fillets take material away on balance")
    }

    private companion object {
        const val RADIUS = 2.0

        /** The most cells searched; 3,962 measured, 204,581 before. */
        const val CELLS = 20_000L
    }
}
