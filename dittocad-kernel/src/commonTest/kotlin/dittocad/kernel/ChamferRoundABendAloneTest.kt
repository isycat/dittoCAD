package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A chamfer of the bend alone, of a rim that runs on straight either side of it, follows the bend and is no flat cut across it. */
class ChamferRoundABendAloneTest {
    @Test
    fun aBendChamferedAloneIsCutAllAlongIt() {
        val block = Solids.box(Vec3(30.0, 30.0, 6.0), "block").orThrow()
        val post = block.edges.single { it.midpoint.distanceTo(Vec3(30.0, 30.0, 3.0)) < 1e-9 }
        val rounded = Blends.fillet(block, listOf(post), BEND, "bend").orThrow()
        val rim = rounded.edges.single { it.curve is Circle && it.midpoint.z > 5.0 }
        val before = Blends.chamfer(rounded, listOf(rim), SIZE, "rim", chain = true).orThrow()
        val bend = before.edges.single { it.curve is Circle && it.midpoint.z in 5.0..5.9 }
        val after = Blends.chamfer(before, listOf(bend), SIZE, "chamfer").orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT))
        // The section at the edge's own radius less what it loses towards the axis, at most the chamfer's size.
        val section = SIZE * SIZE * sin(PI / 4) / 2
        val gone = MassProperties.of(before).volume - MassProperties.of(after).volume
        assertTrue(gone > section * (BEND - SIZE) * PI / 2, "$gone gone round the bend")
    }

    private companion object {
        const val BEND = 6.5
        const val SIZE = 0.5
    }
}
