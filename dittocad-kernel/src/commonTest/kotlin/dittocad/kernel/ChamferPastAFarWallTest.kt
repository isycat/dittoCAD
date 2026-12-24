package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** The rim of a slab's round end chamfered alone, a block standing on the slab clear of it: the block's side, run on, crosses the rim. */
class ChamferPastAFarWallTest {
    private fun slab(): Body {
        val block = Solids.box(Vec3(LONG, 2 * WIDE, HIGH), "slab", Frame(Vec3(-LONG, -WIDE, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val round = Solids.cylinder(WIDE, HIGH, "round", Frame.WORLD).orThrow()
        return Booleans.union(block, round).orThrow()
    }

    private fun Body.withBlock(): Body {
        val out = Vec3(1.0, 1.0, 0.0) / sqrt(2.0)
        val frame = Frame(out * (WIDE - CLEAR - 1.0) + Vec3(0.0, 0.0, HIGH), out, Vec3(-1.0, 1.0, 0.0) / sqrt(2.0))
        return Booleans.union(this, Solids.box(Vec3(1.0, 1.0, 1.0), "block", frame).orThrow()).orThrow()
    }

    private fun Body.rim(): Edge =
        edges.single { it.midpoint.distanceTo(Vec3(WIDE, 0.0, HIGH)) < 1e-6 && abs(it.startVertex.position.x) < 1e-6 }

    private fun wallsOf(body: Body, size: Double): List<Face> {
        val ask = ChamferAsk(body, listOf(body.rim()), emptySet(), Section.Flat(size, size), "chamfer", Tolerance.DEFAULT)
        return CarriedChamferContext(ask, body.rim(), body.facesOn(body.rim())).walls
    }

    @Test
    fun aBlockTheChamferNeverReachesDoesNotEndIt() {
        val before = slab().withBlock()
        assertEquals(emptyList(), wallsOf(before, SIZE))
        assertEquals(1, wallsOf(before, CLEAR + SIZE).size, "one that reaches the block ends there")
    }

    @Test
    fun theBlockChangesNothing() {
        val taken = listOf(slab(), slab().withBlock()).map { before ->
            val after = Blends.chamfer(before, listOf(before.rim()), SIZE, "chamfer").orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT))
            (MassProperties.of(before).volume - MassProperties.of(after).volume) to after.faces.size - before.faces.size
        }
        assertEquals(taken.first().first, taken.last().first, 1e-6)
        assertEquals(taken.first().second, taken.last().second)
    }

    private companion object {
        const val WIDE = 20.0
        const val LONG = 30.0
        const val HIGH = 5.0
        const val SIZE = 0.5
        const val CLEAR = 2.0
    }
}
