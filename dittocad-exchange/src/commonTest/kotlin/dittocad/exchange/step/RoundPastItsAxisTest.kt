package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDE = 5.0
private const val THIN = 3.55
private const val STEP = 20.0
private const val TOP = 50.0
private const val ROUND = 8.0
private const val NEAR = 1e-9

/**
 * A round larger than the shaft it runs round, its tube's centre across the axis, is the inner part of a torus whose
 * tube crosses its axis: written as STEP's degenerate torus with its inner part chosen, and read back the same solid.
 */
class RoundPastItsAxisTest {
    @Test
    fun aRoundLargerThanItsShaftIsWrittenAndReadBack() {
        val section = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(WIDE, 0.0), Vec2(WIDE, STEP), Vec2(THIN, STEP), Vec2(THIN, TOP), Vec2(0.0, TOP)),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val shaft = Solids.revolve(section, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "shaft").orThrow()
        val edges = listOf("shaft.side1" to "shaft.side2", "shaft.side2" to "shaft.side3").map { (a, b) ->
            Blends.edgesBetween(shaft, FaceName(a), FaceName(b)).single()
        }
        val made = Blends.fillet(shaft, edges, ROUND, "fillet").orThrow()
        val text = StepExport.write("shaft", listOf(StepSolid("shaft", made)), "2026-12-23T00:00:00")
        assertTrue("DEGENERATE_TOROIDAL_SURFACE" in text && ".F." in text, "the inner part of a degenerate torus")
        val read = StepImport.read(text).single().body
        assertEquals(emptyList(), BodyCheck.findings(read), "a sound solid")
        assertEquals(made.properties.volume, read.properties.volume, NEAR * made.properties.volume, "the same solid")
        assertTrue(read.faces.any { (it.surface as? Torus)?.major == WIDE - ROUND }, "its round's centre across the axis")
    }
}
