package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer that turns round a rounded corner is one chamfer, whichever of its faces is moved (the door stop's base:
 * its 0.4 mm chamfer runs along three sides and round two corners, and no face of it moved at all, "the edge between
 * ... would cross the edge between ...", each taken alone and its neighbours left where they were).
 */
class ChamferChainMoveTest {
    private val bottom = FaceName("box.bottom")

    /** A 30 × 20 × 10 block, one upright edge rounded 4, with [size] cut off its bottom edge along both sides of that corner and round it. */
    private fun chamfered(size: Double): Body {
        val block = box(30.0, 20.0, 10.0)
        val rounded = Blends.fillet(block, Blends.edgesBetween(block, FaceName("box.side0"), FaceName("box.side1")), 4.0, "round").orThrow()
        return Blends.chamfer(rounded, Blends.edgesBetween(rounded, bottom, FaceName("box.side0")), size, "cut", chain = true).orThrow()
    }

    private fun stretches(body: Body) = body.faces.filter { it.name.value.startsWith("cut") }

    @Test
    fun aStretchPushedInCutsTheWholeChamferLarger() {
        val body = chamfered(1.0)
        val (flats, turns) = stretches(body).partition { it.surface is Plane }
        assertEquals(2 to 1, flats.size to turns.size, "two flat stretches and the turn between them")
        assertTrue(turns.single().surface is Cone, "the turn is a cone")
        val larger = checkedProperties(chamfered(1.5)).volume
        for (stretch in stretches(body)) {
            val moved = Shells.moveFace(body, stretch.name, -0.5 / sqrt(2.0)).orThrow()
            assertNear(larger, checkedProperties(moved).volume, relative = 1e-9, what = "cut 1.5 all along, by ${stretch.name}")
            assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "each face under its name")
        }
    }

    @Test
    fun aStretchPulledOutClosesTheWholeChamferAtItsSharpEdgeAndPastStaysSharp() {
        val body = chamfered(1.0)
        val closes = 1.0 / sqrt(2.0)
        val sharp = checkedProperties(chamfered(1e-6)).volume
        for (stretch in stretches(body)) {
            val range = Shells.moveRange(body, stretch.name)
            assertTrue(abs(range.endInclusive - closes) <= 1e-9, "out until it closes: $range")
            val closed = Shells.moveFace(body, stretch.name, range.endInclusive).orThrow()
            assertNear(sharp, checkedProperties(closed).volume, relative = 1e-9, what = "the sharp edge back")
            assertTrue(stretches(closed).isEmpty(), "no stretch of the chamfer is left")
            // Past where it closes, the edge stays sharp: never refused (KB-30).
            val past = Shells.moveFace(body, stretch.name, closes + 0.1).orThrow()
            assertNear(sharp, checkedProperties(past).volume, relative = 1e-9, what = "past, the sharp edge still")
            assertTrue(stretches(past).isEmpty(), "past, no stretch of the chamfer is left")
        }
    }
}
