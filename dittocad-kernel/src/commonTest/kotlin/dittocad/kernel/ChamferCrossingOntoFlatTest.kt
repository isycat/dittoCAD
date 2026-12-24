package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A hole's rim that lies partly on a rounded edge and partly on the flat face the round runs into: the chamfer of the part
 * on the round, whose side passes over onto the flat face before the rim does.
 */
class ChamferCrossingOntoFlatTest {
    @Test
    fun aRimOnARoundIsChamferedOnTheFaceItsSideCrossesOnto() {
        val block = Solids.box(Vec3(LONG, LONG, HIGH), "block").orThrow()
        val along = block.edges.single { it.midpoint.distanceTo(Vec3(LONG / 2, 0.0, HIGH)) < NEAR }
        val slab = Blends.fillet(block, listOf(along), ROUND, "round").orThrow()
        val drill = Solids.cylinder(HOLE, HIGH + 2.0, "drill", Frame.fromZ(Vec3(LONG / 2, ROUND - OFF, -1.0), Vec3.Z)).orThrow()
        val body = Booleans.subtract(slab, drill).orThrow()
        val rim = body.edges.single { edge ->
            edge.midpoint.z in HIGH / 2..HIGH - NEAR && listOf(edge.startVertex, edge.endVertex).all { it.position.z > HIGH - NEAR }
        }
        val made = Blends.chamfer(body, listOf(rim), SIZE, "bevel").orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message })
        val corners = made.vertices.filter { at -> body.vertices.none { it.position.distanceTo(at.position) < NEAR } }
        val ends = listOf(rim.startVertex.position, rim.endVertex.position)
        val sides = corners.filter { at -> ends.any { it.distanceTo(at.position) in SIZE - NEAR..SIZE + NEAR } }
        assertEquals(2 * ends.size, sides.size, "both sides of the chamfer are its size from the rim at both ends")
        sides.forEach { assertEquals(Containment.BOUNDARY, body.locate(it.position, Tolerance.DEFAULT)) }
    }

    private companion object {
        const val LONG = 10.0
        const val HIGH = 5.0
        const val ROUND = 2.0
        const val HOLE = 1.0
        const val OFF = 0.25
        const val SIZE = 0.5
        const val NEAR = 1e-6
    }
}
