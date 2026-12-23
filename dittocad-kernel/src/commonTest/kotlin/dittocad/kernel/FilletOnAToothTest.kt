package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The bevelled end of a narrow tooth on a shaft, one of its edges filleted by a ball wider than the tooth: the cut takes
 * the tooth's corner down to the shaft and no more. Carried on past the tooth it cut into the shaft and the teeth beside
 * it, and left a flat wall of its own standing there.
 */
class FilletOnAToothTest {
    /** A shaft with a pointed tooth at each of [turns], in teeth, their ends bevelled with the shaft's radius left at the top. */
    private fun toothed(turns: List<Int>): Body {
        val shaft = Solids.cylinder(ROOT, LONG, "shaft").orThrow()
        val teeth = turns.map { k ->
            val at = { angle: Double, radius: Double -> Vec2(radius * cos(angle), radius * sin(angle)) }
            val turn = k * PITCH
            val foot = listOf(at(turn - HALF, ROOT), at(turn, TIP), at(turn + HALF, ROOT), at(turn, ROOT / 2))
            Solids.extrude(Profile.polygon(foot), Frame.WORLD, LONG, "tooth$k").orThrow()
        }
        val whole = teeth.fold(shaft) { made, tooth -> Booleans.union(made, tooth).orThrow() }
        val turned = listOf(Vec2(0.0, 0.0), Vec2(WIDE, 0.0), Vec2(WIDE, LONG - (WIDE - ROOT)), Vec2(ROOT, LONG), Vec2(0.0, LONG))
        val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val bevel = Solids.revolve(Profile.polygon(turned), upright, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "bevel").orThrow()
        return Booleans.intersect(whole, bevel).orThrow()
    }

    private fun filleted(body: Body): Body {
        val edge = body.edges.single { edge ->
            val (cones, others) = body.facesOn(edge).partition { it.surface is Cone }
            val side = others.singleOrNull()
            cones.size == 1 && side != null && side.name.value.startsWith("tooth0") && edge.midpoint.y > 0.0
        }
        return Blends.filletMade(body, listOf(edge), SIZE, "f").orThrow()
    }

    private fun volume(body: Body) = MassProperties.of(body).volume

    @Test
    fun aFilletWiderThanAToothTakesItsCornerAloneDownToTheShaft() {
        val body = toothed(listOf(-1, 0, 1))
        val made = filleted(body)
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(1, made.faces.count { it.name.value.startsWith("f") }, "${made.faces.map { it.name }}")
        for (beside in body.faces.filter { it.name.value.startsWith("tooth1") || it.name.value.startsWith("tooth-1") }) {
            assertTrue(made.faces.any { it === beside }, "${beside.name} of a tooth beside it stays as it was")
        }
        // The shaft within the teeth keeps all it had, and a tooth alone on it loses as much.
        val inside = Solids.cylinder(ROOT, LONG, "inside").orThrow()
        assertEquals(PI * ROOT * ROOT * LONG, volume(Booleans.intersect(made, inside).orThrow()), 1e-6)
        val alone = toothed(listOf(0))
        assertEquals(volume(alone) - volume(filleted(alone)), volume(body) - volume(made), 1e-7)
        assertTrue(made.faces.any { it.surface is Cylinder })
    }

    private companion object {
        const val ROOT = 3.3
        const val TIP = 3.5
        const val WIDE = 4.0
        const val LONG = 5.0
        const val SIZE = 0.5
        const val PITCH = 5 * PI / 180
        const val HALF = 2.2 * PI / 180
    }
}
