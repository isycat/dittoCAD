package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SLEEVE = 5.0
private const val MAJOR = 0.4
private const val MINOR = 0.2

/** Where round the sleeve the ring lies: off any axis, as the lever's round does. */
private const val ANGLE = 0.7

/** How near the share of the ring each side of the sleeve must come to what the ring that touches it gives. */
private const val SHARE = 1e-5

/**
 * The same, where the surfaces cross at a few thousandths of a degree: the two halves of the tube, mirror images, are
 * measured a few millionths apart there (open: docs/kernel.md). A ring wholly on one side is half of it off.
 */
private const val SHALLOW_SHARE = 1e-4

/** The sleeve: a bore's wall of 5 mm about z. */
private fun sleeve(): Body = Solids.cylinder(SLEEVE, 6.0, "sleeve", Frame(Vec3(0.0, 0.0, -3.0), Vec3.X, Vec3.Y)).orThrow()

/**
 * A ring about an axis beside the sleeve's, whose tube's inner equator touches the sleeve, moved [nudge] out across it.
 * Its two halves meet along both equators, so the inner one is an edge.
 */
private fun ring(nudge: Double): Body {
    val radial = Vec3(cos(ANGLE), sin(ANGLE), 0.0)
    val inner = Vec2(MAJOR - MINOR, 0.0)
    val outer = Vec2(MAJOR + MINOR, 0.0)
    val middle = Vec2(MAJOR, 0.0)
    return Solids.revolve(
        Profile(ProfileLoop.Path(inner, listOf(Segment.ArcTo(outer, middle, true), Segment.ArcTo(inner, middle, true)))),
        Frame(radial * (SLEEVE - (MAJOR - MINOR) + nudge), radial, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "ring",
    ).orThrow()
}

/**
 * A ring's tube whose inner equator, an edge, crosses a sleeve within the tolerance of touching it. Its two crossings
 * lie microns apart, where the curves the sleeve meets the tube's halves in end; taken for one touch, each curve met one
 * stop, nothing was cut, and the whole ring came back inside the sleeve and nothing outside it.
 */
class RingGrazingSleeveTest {
    private val touching = shares(0.0)

    private fun shares(nudge: Double, share: Double = SHARE): Pair<Double, Double> {
        val (sleeve, ring) = sleeve() to ring(nudge)
        val inside = Booleans.intersect(sleeve, ring).orThrow()
        val outside = Booleans.subtract(ring, sleeve).orThrow()
        listOf(inside, outside).forEach { assertTrue(BodyCheck.findings(it).isEmpty(), "nudge $nudge: ${BodyCheck.findings(it)}") }
        val (a, b) = MassProperties.of(inside).volume to MassProperties.of(outside).volume
        assertTrue(abs(a + b - MassProperties.of(ring).volume) <= share * (a + b), "nudge $nudge: $a + $b is not the ring")
        return a to b
    }

    private fun agrees(nudge: Double, share: Double = SHARE) {
        val (inside, outside) = shares(nudge, share)
        val said = "nudge $nudge: $inside inside and $outside outside, against $touching where it touches"
        assertTrue(abs(inside - touching.first) <= share * touching.first, said)
        assertTrue(abs(outside - touching.second) <= share * touching.second, said)
    }

    @Test
    fun crossingsMicronsApartCutTheRing() = listOf(1e-8, 3e-8, 9e-8).forEach(::agrees)

    /**
     * Nearer touching, the surfaces cross at a few thousandths of a degree beside the inner equator, and what rounding
     * leaves of a point's distances from them, over that sine, made every Newton step onto their curve longer than one
     * that counts as settled: the curve was lost.
     */
    @Test
    fun crossingsAtAFewThousandthsOfADegreeAreFollowed() {
        listOf(1e-12, 1e-11, 1e-10, -1e-10, 1e-9, 3e-9).forEach { agrees(it, SHALLOW_SHARE) }
    }
}
