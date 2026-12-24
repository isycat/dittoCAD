package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A boss standing on a shaft, its foot rounded, read from a file that writes the fillet as splines: the boss made wider
 * keeps its foot's fillet at its radius, rolled round the wider boss, as the same boss drawn that wide has it.
 */
class FittedFootDragTest {
    /** Half a shaft with a boss across it, cut through the boss's axis, so its foot is one fillet that ends at the cut. */
    private fun halved(boss: Double): Body {
        val shaft = Solids.cylinder(SHAFT, LONG, "shaft", Frame(Vec3(-LONG / 2, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()
        val stud = Solids.cylinder(boss, HIGH, "boss").orThrow()
        val whole = Booleans.union(shaft, stud).orThrow()
        val solids = { edge: Edge -> whole.facesOn(edge).map { it.name.value.substringBefore('.') }.toSet() }
        val foot = whole.edges.filter { solids(it) == setOf("shaft", "boss") }
        val rounded = Blends.fillet(whole, foot, FOOT, "foot").orThrow()
        val half = Solids.box(Vec3(2 * LONG, LONG, 2 * LONG), "half", Frame(Vec3(-LONG, 0.0, -LONG), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.subtract(rounded, half).orThrow()
    }

    @Test
    fun aBossMadeWiderKeepsTheFittedFilletAtItsFoot() {
        val text = StepExport.write("boss", listOf(StepSolid("boss", halved(BOSS))), "2026-11-16T00:00:00")
        val body = StepImport.read(text).single().body
        assertTrue(body.faces.any { it.surface is BSplineSurface }, "the file writes the foot as splines")
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius == BOSS }
        val moved = Shells.moveFace(body, wall.name, BY).orThrow()
        val drawn = MassProperties.of(halved(BOSS + BY)).volume
        assertEquals(drawn, MassProperties.of(moved).volume, FITTED * drawn)
    }

    private companion object {
        const val SHAFT = 15.0
        const val LONG = 60.0
        const val HIGH = 30.0
        const val BOSS = 4.0
        const val FOOT = 1.0
        const val BY = 0.5

        /** How closely the file's splines hold the foot, as a share of the volume. */
        const val FITTED = 1e-6
    }
}
