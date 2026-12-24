package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.halfSpaceBox
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A thin round leaning to the pull, drafted about its slanted end: the drafted face swings several times the round's size away. */
class DraftFarFromItsFaceTest {
    @Test
    fun aDraftFarFromItsRoundIsAnsweredInBoundedWork() {
        val body = quarter(LONG, -2.0)
        val before = ContactWork.rates
        drafted(body)
        assertTrue(ContactWork.rates - before < FEW)
    }

    @Test
    fun aDraftedRoundThatRunsOutToATipIsMadeInBoundedWork() {
        val before = TracingWork.pieces
        // The faces close to a tip below the bar's far end, so a longer bar leaves the same body.
        listOf(LONG, LONGER).forEach { long ->
            val made = drafted(quarter(long, 0.0)).orThrow()
            assertTrue(BodyCheck.findings(made, Tolerance.DEFAULT).isEmpty())
            assertEquals(TIP, MassProperties.of(made).volume, 1e-3)
        }
        assertTrue(TracingWork.pieces - before < FEW_PIECES)
    }

    /** A quarter of a round bar [long] from [y] on, cut off slanting below [NEUTRAL]. */
    private fun quarter(long: Double, y: Double): Body {
        val quarter = Booleans.intersect(cylinder(1.0, long), box(2.0, 2.0, long, Vec3(-2.0, y, 0.0))).orThrow()
        val above = checkNotNull(halfSpaceBox(Plane(NEUTRAL), true, quarter.bounds to long, "above", Tolerance.DEFAULT))
        return Booleans.intersect(quarter, above).orThrow()
    }

    private fun drafted(body: Body) = Shells.draft(body, setOf(body.faces.single { it.surface is Cylinder }.name), PI / 60, NEUTRAL)

    private companion object {
        const val LONG = 12.0
        const val LONGER = 20.0
        const val LEAN = 3 * PI / 20
        val NEUTRAL = Frame(Vec3(0.0, 0.0, 5.0), Vec3(cos(LEAN), 0.0, -sin(LEAN)), Vec3.Y)

        /** The tip's volume, summed over a grid of its points: within the slanted end's ellipse drawn in by the draft at each height. */
        const val TIP = 0.732

        /** Following the exact projections of its edges took 28,706. */
        const val FEW = 1000L

        /** With its face run on at another speed than it ends with, over 866,000 pieces were bounded without an end. */
        const val FEW_PIECES = 50_000L
    }
}
