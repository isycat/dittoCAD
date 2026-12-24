package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** A chamfer of a rib on a shaft, lower than the chamfer, another close beside it as the turns of a thread lie: the other stays whole. */
class ChamferBesideTheNextRibTest {
    private val top = sqrt(SHAFT * SHAFT - KEY * KEY) + HIGH
    private val along = Vec3(1.0, 1.0, 1.0).normalized()
    private val out = Vec3(1.0, -1.0, 0.0).normalized()
    private val side = along cross out

    private fun rib(name: String, from: Double, to: Double): Body =
        Solids.box(Vec3(top, to - from, LONG), name, Frame(side * from, out, side)).orThrow()

    private fun taken(ribs: List<Body>): Double {
        val shaft = Solids.cylinder(SHAFT, LONG, "shaft", Frame.fromZ(Vec3.ZERO, along)).orThrow()
        val before = ribs.fold(shaft) { on, rib -> Booleans.union(on, rib).orThrow() }
        val crest = out * top + side * KEY + along * (LONG / 2)
        val edge = before.edges.single { it.midpoint.distanceTo(crest) < 1e-6 }
        val after = Blends.chamfer(before, listOf(edge), SIZE, "chamfer").orThrow()
        assertEquals(before.faces.size, after.faces.size, "the bevel in place of the rib's side")
        return MassProperties.of(before).volume - MassProperties.of(after).volume
    }

    @Test
    fun theOtherRibIsLeftWhole() {
        val rib = rib("rib", -KEY, KEY)
        assertEquals(taken(listOf(rib)), taken(listOf(rib, rib("next", KEY + GAP, KEY + GAP + 1.0))), 1e-6)
    }

    private companion object {
        const val SHAFT = 10.0
        const val KEY = 2.0
        const val HIGH = 0.3
        const val LONG = 8.0
        const val GAP = 0.1
        const val SIZE = 0.5
    }
}
