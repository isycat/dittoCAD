package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val ROUND = 1.65
private const val BALL = 0.5

/** How far the spine's plane leans off square to the round's axis: a traced centre path's rounding. */
private const val TILT = 6e-8

private const val FROM = 0.1
private const val TO = 6.0
private const val SAMPLES = 2000

/**
 * Tangents measured for the box: the stretches that may still bulge past the points found, measured 92,778; every place
 * the edge turns along an axis, halved for, ran on past ten minutes.
 */
private const val RATES = 100_000

/**
 * A fillet's edge round a peg, its plane leaning a hair off square to the peg's axis: its box is found from the few
 * places that reach past the rest. Every place it turns along the axis was halved for, a tangent measured a million
 * times on each of its pieces, a minute for one edge's box (a chassis's fillet round a cone's rim).
 */
class ContactEdgeBoxWorkTest {
    private val leaning = Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3(0.0, cos(TILT), sin(TILT)))
    private val contact = ContactCurve(Circle(leaning, ROUND + BALL), Cylinder(Frame.WORLD, ROUND))

    @Test
    fun anEdgeAllButSquareToAnAxisIsBoxedFromFewTangents() {
        val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)
        val before = ContactWork.rates
        val box = Aabb.of(listOf(contact.point(FROM), contact.point(TO)) + contact.outermost(axes, FROM, TO).map(contact::point))
        val asked = ContactWork.rates - before
        assertTrue(asked <= RATES, "the box took $asked tangents")
        val reach = Tolerance.DEFAULT.linear
        (0..SAMPLES).map { contact.point(FROM + (TO - FROM) * it / SAMPLES) }.forEach { p ->
            assertTrue(box.contains(p, reach), "$p lies outside the box $box")
        }
    }
}
