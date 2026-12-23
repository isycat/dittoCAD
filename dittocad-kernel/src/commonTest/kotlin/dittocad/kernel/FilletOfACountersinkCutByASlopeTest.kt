package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet of the edge where a slope cuts through a hole's countersink. The edge ends on the face the countersink is
 * sunk in, at a shallow angle, so the cutter's round face is trimmed there and has an edge more than its two contacts
 * and two ends. Where that face touches the cone it rests on is its own contact edge: it was searched for in cells
 * instead, to the limit of the search. Counted here is that work alone, at a size past what the countersink holds;
 * the smaller fillet is held to its closed form's neighbour, a volume worked out apart from this kernel.
 */
class FilletOfACountersinkCutByASlopeTest {
    /** A block with a hole 3 mm round up from its front, countersunk to 4 mm, and a slope through the countersink's rim. */
    private fun sloped(): Body {
        val block = Solids.box(Vec3(20.0, 10.0, 20.0), "block").orThrow()
        val outline = listOf(Vec2(0.0, -1.0), Vec2(5.0, -1.0), Vec2(3.0, 1.0), Vec2(3.0, 11.0), Vec2(0.0, 11.0))
        val upright = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val sink = Solids.revolve(Profile.polygon(outline), Frame(Vec3(10.0, 0.0, 10.0), Vec3.X, Vec3.Y), upright, 2 * PI, "sink").orThrow()
        val holed = Booleans.subtract(block, sink).orThrow()
        val along = Vec3(0.0, 1.0, 1.0) * (1 / sqrt(2.0))
        val past = Solids.box(Vec3(22.0, 20.0, 20.0), "past", Frame(Vec3(-1.0, 0.0, 13.0) - along * 5.0, Vec3.X, along)).orThrow()
        return Booleans.subtract(holed, past).orThrow()
    }

    @Test
    fun theCutterIsNotSearchedAgainstTheConeItRestsOn() {
        val body = sloped()
        val before = TracingWork.cells
        Blends.fillet(body, listOf(edgeOf(body)), LARGE, "round")
        val cells = TracingWork.cells - before
        // The search for where the two touch gave up after 200,000 cells.
        assertTrue(cells < FEW_CELLS, "$cells cells searched")
    }

    @Test
    fun theSmallerFilletTakesWhatAnotherKernelTakes() {
        val body = sloped()
        val made = Blends.fillet(body, listOf(edgeOf(body)), RADIUS, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(TAKEN, MassProperties.of(body).volume - MassProperties.of(made).volume, TAKEN / 1000)
    }

    private fun edgeOf(body: Body) = body.edges.single { edge ->
        val faces = body.facesOn(edge)
        faces.any { it.surface is Cone } && faces.any { it.name.value.contains("past") }
    }

    private companion object {
        const val RADIUS = 0.5
        const val LARGE = 0.8
        const val FEW_CELLS = 100L

        // What the fillet takes, worked out apart from this kernel.
        const val TAKEN = 0.29374
    }
}
