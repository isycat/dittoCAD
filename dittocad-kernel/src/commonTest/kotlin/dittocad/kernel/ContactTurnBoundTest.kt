package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * How far a fillet's contact with a plane, a cylinder or a sphere is taken to turn over each of its pieces. A ball
 * four times as large as the round it rolls over shrinks the spine's motion round it fivefold, and a bound that divides
 * the round's own bending by that shrink twice held a door stop's contacts to turns hundreds of times their real ones:
 * each extreme of their boxes was halved for thousands of tangents. Each bound must still hold the real turn.
 */
class ContactTurnBoundTest {
    private val round = Cylinder(Frame.WORLD, ROUND)

    // A spine round the round, tilted so it runs mostly along it, as a fillet's along the side of a peg.
    private val alongPeg = ContactCurve(tilted(ROUND + BALL), round)

    private val contacts = listOf(
        alongPeg,
        // Round the peg, square to its axis.
        ContactCurve(Circle(Frame.WORLD, ROUND + BALL), round),
        // Inside a bore.
        ContactCurve(tilted(BORE - BALL), Cylinder(Frame.WORLD, BORE)),
        // Over a ball's cap and inside a hollow one.
        ContactCurve(Circle(Frame(Vec3(0.0, 0.0, HEIGHT), Vec3.X, Vec3.Y), sideOf(ROUND + BALL, HEIGHT)), Sphere(Frame.WORLD, ROUND)),
        ContactCurve(Circle(Frame(Vec3(0.0, 0.0, HEIGHT), Vec3.X, Vec3.Y), sideOf(BORE - BALL, HEIGHT)), Sphere(Frame.WORLD, BORE)),
        // Over a torus's tube, round its axis and round the tube, and inside the tube.
        ContactCurve(
            Circle(Frame(Vec3(0.0, 0.0, HEIGHT / 2), Vec3.X, Vec3.Y), MAJOR + sideOf(TUBE + TUBE, HEIGHT / 2)),
            Torus(Frame.WORLD, MAJOR, TUBE),
        ),
        ContactCurve(Circle(Frame(Vec3(MAJOR, 0.0, 0.0), Vec3.X, Vec3.Z), TUBE + TUBE), Torus(Frame.WORLD, MAJOR, TUBE)),
        ContactCurve(Circle(Frame(Vec3(MAJOR, 0.0, 0.0), Vec3.X, Vec3.Z), TUBE), Torus(Frame.WORLD, MAJOR, TUBE * 2.5)),
        // Over a floor.
        ContactCurve(tilted(ROUND + BALL), Plane(Frame(Vec3(0.0, 0.0, -BALL), Vec3.X, Vec3.Y))),
    )

    @Test
    fun eachPieceTurnsNoMoreThanItsBound() {
        contacts.forEach { contact ->
            contact.pieces().forEach { (from, to, bend) ->
                val tangents = (0..SAMPLES).map { contact.derivative(from + (to - from) * it / SAMPLES).normalized() }
                val turned = tangents.zipWithNext().sumOf { (a, b) -> acos((a dot b).coerceIn(-1.0, 1.0)) }
                assertTrue(turned <= bend, "$contact turns $turned from $from to $to, bound $bend")
            }
        }
    }

    @Test
    fun aContactAlongAPegIsHeldNearItsRealTurn() {
        val before = ContactWork.rates
        listOf(Vec3.X, Vec3.Y, Vec3.Z).forEach { alongPeg.extremes(it, FROM, TO) }
        val asked = ContactWork.rates - before
        assertTrue(asked <= RATES, "its box took $asked tangents")
    }

    @Test
    fun aPartOfAPieceIsTakenToBendNoMoreThanThePiece() {
        contacts.forEach { contact ->
            val bent = contact.pieces(FROM to TO).maxOf { (from, to, bend) -> bend / contact.point(from).distanceTo(contact.point(to)) }
            var width = TO - FROM
            repeat(HALVINGS) {
                width /= 2
                val (from, to, bend) = contact.pieces(FROM to FROM + width).last()
                val chord = contact.point(from).distanceTo(contact.point(to))
                assertTrue(bend <= bent * chord * (1 + 1e-6), "$contact is taken to turn $bend over $chord mm")
                val turned = acos((contact.derivative(from).normalized() dot contact.derivative(to).normalized()).coerceIn(-1.0, 1.0))
                assertTrue(turned <= bend + 1e-7, "$contact turns $turned from $from to $to, bound $bend")
            }
        }
    }

    private fun tilted(radius: Double) = Ellipse(Frame(Vec3.ZERO, Vec3(cos(TILT), 0.0, sin(TILT)), Vec3.Y), radius / cos(TILT), radius)

    private fun sideOf(distance: Double, height: Double) = kotlin.math.sqrt(distance * distance - height * height)

    private companion object {
        const val ROUND = 1.0
        const val BORE = 6.0
        const val BALL = 4.0
        const val TILT = 1.3
        const val HEIGHT = 0.6
        const val MAJOR = 3.0
        const val TUBE = 0.25
        const val SAMPLES = 400
        const val FROM = 0.2
        const val TO = 2.9

        // 690 245 where the round's bending was divided by the shrink twice.
        const val RATES = 5_000L
        const val HALVINGS = 12
    }
}
