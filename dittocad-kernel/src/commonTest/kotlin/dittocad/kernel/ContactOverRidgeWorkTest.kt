package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A ball much larger than a round it rolls along, as a fillet past a wall rolls over the round at the wall's foot: its
 * centre runs round a circle far out from the round's tube, and where it touches the tube the map onto it shrinks the
 * centre's motion to a seventh. Its contact is a circle, whose extremes along an axis are found: the bound on how it
 * turns follows from how sharp the round is, not from the shrink read at the ends grown by a margin, which reached a
 * whole shrink and left no bound at all, and the search ends.
 */
class ContactOverRidgeWorkTest {
    private val round = Torus(Frame.WORLD, MAJOR, MINOR)
    private val centres = Circle(
        Frame(Vec3(0.0, 0.0, (MINOR + BALL) * sin(LEAN)), Vec3.X, Vec3.Y),
        MAJOR + (MINOR + BALL) * cos(LEAN),
    )
    private val contact = ContactCurve(centres, round)
    private val axis = Vec3(1.0, 0.3, 0.2).normalized()

    @Test
    fun aContactOverASharpRoundHasItsExtremesFound() {
        val before = ContactWork.rates
        // An extreme may be found once from either side of where two pieces of the search meet.
        val found = contact.extremes(axis).map { (it % (2 * PI) + 2 * PI) % (2 * PI) }.sorted()
            .fold(emptyList<Double>()) { kept, at -> if (kept.isNotEmpty() && at - kept.last() <= FOUND) kept else kept + at }
        val asked = ContactWork.rates - before
        // The contact is a circle about Z: along the axis its extremes lie where its radius points along the axis's part across Z.
        val expected = listOf(kotlin.math.atan2(axis.y, axis.x), kotlin.math.atan2(axis.y, axis.x) + PI).sorted()
        assertEquals(2, found.size, "a circle has two extremes along an axis: $found")
        found.zip(expected).forEach { (at, want) -> assertTrue(abs(at - want) <= FOUND, "an extreme at $at, not $want") }
        assertTrue(asked <= RATES, "the extremes took $asked rates")
    }

    private companion object {
        const val MAJOR = 12.0
        const val MINOR = 0.8
        const val BALL = 4.8
        const val LEAN = 0.4
        const val FOUND = 1e-6
        const val RATES = 300_000L
    }
}
