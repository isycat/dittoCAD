package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedChamfer
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The rim of a slot in a shaft, round one of the slot's corners, whose radius is smaller than the chamfer: the wedge that stops
 * flat at both ends of that piece folds over itself on the way, and the chamfer cut with it is whole all the same.
 */
class ChamferOfATightSlotCornerTest {
    @Test
    fun aCornerTighterThanTheChamferIsChamfered() {
        val block = box(SHAFT * 2, 3.0, 6.0, Vec3(0.0, 0.0, 7.0), "slot")
        val along = block.edges.filter { abs(it.startVertex.position.x - it.endVertex.position.x) > 1.0 }
        val slot = Blends.fillet(block, along, CORNER, "corner").orThrow()
        val body = Booleans.subtract(cylinder(SHAFT, 20.0, name = "shaft"), slot).orThrow()
        val rims = body.edges.filter { edge ->
            !edge.isClosed && edge.midpoint.y > 1.0 && body.facesOn(edge).all { it.surface is Cylinder }
        }
        assertEquals(2, rims.size)
        rims.forEach { rim ->
            val made = checkNotNull(
                CarriedChamfer.of(body, listOf(rim), Section.Flat(SIZE), "bevel", Tolerance.DEFAULT, stopping = true),
            )
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message })
        }
    }

    private companion object {
        const val SHAFT = 6.0
        const val CORNER = 0.45
        const val SIZE = 0.5
    }
}
