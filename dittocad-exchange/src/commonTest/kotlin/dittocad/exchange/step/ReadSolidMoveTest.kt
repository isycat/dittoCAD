package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A face of a solid read from a file moves as one of the kernel's own does. The file's edges lie as near its faces as
 * its writer put them, its fillet a B-spline between closed edges on B-splines: neither is the move's fault.
 */
class ReadSolidMoveTest {
    /** A cylinder cut aslant and filleted round the cut, written to STEP and read back: the fillet comes back a B-spline. */
    private fun read(): Body {
        val slanted = Booleans.subtract(
            Solids.cylinder(RADIUS, 20.0, "cylinder", Frame.WORLD).orThrow(),
            Solids.box(Vec3(40.0, 40.0, 20.0), "cut", Frame(Vec3(-20.0, -20.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
                .transformed(Transform.translation(Vec3(0.0, 0.0, CUT_HEIGHT)) after Transform.rotation(Vec3.X, SLANT)),
        ).orThrow()
        val filleted = Blends.fillet(slanted, Blends.edgesBetween(slanted, FaceName("cylinder.side0"), FaceName("cut.bottom")), FILLET, "f")
        val text = StepExport.write("filleted", listOf(StepSolid("filleted", filleted.orThrow())), "2026-11-10T00:00:00")
        return StepImport.read(text).single().body.also { body -> assertTrue(body.faces.any { it.surface is BSplineSurface }) }
    }

    @Test
    fun aFlatFaceOfASolidReadFromAFileMoves() {
        val body = read()
        val moved = Shells.moveFace(body, BOTTOM, MOVE).orThrow()
        val grown = MassProperties.of(moved).volume - MassProperties.of(body).volume
        assertTrue(abs(grown - PI * RADIUS * RADIUS * MOVE) <= 1e-9 * grown, "the solid grew by $grown mm³")
    }

    /**
     * The floor goes up past the low side of the fillet's rim, the solid cut there, to the top of the fillet's arc on the
     * high side, where nothing is left; between the two it moves.
     */
    @Test
    fun aFlatFaceOfASolidReadFromAFileGoesOnPastTheFilletToTheSolidsTop() {
        val body = read()
        val range = Shells.moveRange(body, BOTTOM)
        val top = CUT_HEIGHT + (RADIUS - FILLET) * tan(SLANT) - FILLET / cos(SLANT) + FILLET
        assertEquals(Double.POSITIVE_INFINITY, range.endInclusive, "out, it goes on")
        assertTrue(abs(range.start + top) <= 2e-3, "in, it goes on to the solid's top at $top: $range")
        val cut = Shells.moveFace(body, BOTTOM, -PAST_RIM).orThrow()
        assertTrue(MassProperties.of(cut).volume < MassProperties.of(body).volume, "past the fillet's low rim, the solid is cut")
    }

    @Test
    fun aFaceBesideTheFilletOfASolidReadFromAFileIsToldItsRangeByFewMoves() {
        val body = read()
        val fillet = body.faces.map { it.surface }.filterIsInstance<BSplineSurface>().single()
        val before = fillet.evaluations
        body.faces.forEach { face -> assertTrue(0.0 in Shells.moveRange(body, face.name), "${face.name.value} has a range") }
        val asked = fillet.evaluations - before
        assertTrue(asked <= RANGES_ASK, "the ranges of the solid's four faces asked $asked evaluations of its fillet")
    }

    private companion object {
        const val RADIUS = 10.0
        const val CUT_HEIGHT = 15.0
        const val SLANT = 0.4
        const val FILLET = 1.0
        const val MOVE = 2.0
        const val PAST_RIM = 14.0
        const val RANGES_ASK = 190_000L
        val BOTTOM = FaceName("cylinder.bottom")
    }
}
