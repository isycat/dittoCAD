package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Rim
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A pin with a slot cut across it near its top: the slot's upper flat meets the pin's wall in an arc, and the wall
 * rises from there to the pin's top. The same wall runs on round the slot down to the pin's foot, which comes round
 * the axis within that arc, the whole pin's length behind the flat. The room a fillet of the arc has was read as the
 * distance to that foot, below nothing, and a fillet put back there was refused with "the radius is too large for these
 * edges: it runs past 2 edges beside it" (the RC buggy's front swing arm, where a fillet of 0.3 mm could not be made
 * 0.15 mm).
 */
class RimRoomBehindTheCircleTest {
    private val pin = cylinder(RADIUS, LENGTH, name = "pin")
    private val slotted = Booleans.subtract(pin, box(RADIUS, 4 * RADIUS, SLOT, Vec3(CUT, -2 * RADIUS, UNDER), "slot")).orThrow()
    private val arc = slotted.edges.filter { it.curve is Circle && !it.isClosed && abs(it.midpoint.z - (UNDER + SLOT)) < 1e-9 }

    @Test
    fun theSlotsUpperFlatMeetsThePinInOneArc() {
        assertEquals(1, arc.size, "the arc under the pin's top")
    }

    @Test
    fun theRimsRoomIsTheWallAboveTheSlotAndNotTheWayBackToTheFoot() {
        val edge = arc.single()
        val uses = slotted.faces.flatMap { face -> face.loops.flatMap { it.coedges }.filter { it.edge === edge }.map { face to it } }
        val room = Rim(edge, uses, Section.Round(FILLET), "under", Tolerance.DEFAULT).limit(setOf(edge), emptySet())
        assertNear(LENGTH - UNDER - SLOT, room, 1e-9, "up to the pin's top")
    }

    @Test
    fun aFilletOfThatArcHasTheRoomUpToThePinsTop() {
        val made = assertIs<Outcome.Done<Body>>(Blends.fillet(slotted, arc, FILLET, "under")).value
        assertEquals(1, made.faces.count { it.surface is Torus }, "the fillet")
        val taken = checkedProperties(slotted).volume - checkedProperties(made).volume
        assertTrue(taken > 0.0 && taken < FILLET * FILLET * 2 * PI * RADIUS, "a convex fillet takes a little: $taken")
    }

    @Test
    fun resizedSmallerItIsThePinFilletedAtThatRadius() {
        val made = Blends.fillet(slotted, arc, FILLET, "under").orThrow()
        val round = made.faces.filter { it.surface is Torus }.mapTo(LinkedHashSet()) { it.name }
        val resized = assertIs<Outcome.Done<Body>>(Rounds.resize(made, round, SMALLER)).value
        val direct = Blends.fillet(slotted, arc, SMALLER, "under").orThrow()
        assertNear(checkedProperties(direct).volume, checkedProperties(resized).volume, 1e-9, "filleted at $SMALLER")
    }

    private companion object {
        const val RADIUS = 5.0
        const val LENGTH = 58.0
        const val UNDER = 50.0
        const val SLOT = 4.0
        const val CUT = 2.0
        const val FILLET = 1.0
        const val SMALLER = 0.5
    }
}
