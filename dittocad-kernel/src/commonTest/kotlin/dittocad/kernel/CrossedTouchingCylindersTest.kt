package dittocad.kernel

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val BIG = 10.0
private const val SMALL = 5.0
private const val HEIGHT = 40.0
private const val ROD = 60.0

/**
 * A rod of half the radius through a cylinder, square to it, its axis half the cylinder's radius off the cylinder's:
 * the rod's far side runs along the inside of the cylinder there, and the two meet in two loops round the rod through
 * that one point of touching, as a NIST test part's slot meets a copy of itself moved (report 405). The point was found
 * twice, each loop traced three times, and the last step of a loop that passed by the point before it came round into
 * it jumped across the point to the far cap: "curves through points where two surfaces touch rather than cross are not
 * built yet".
 */
class CrossedTouchingCylindersTest {
    private val small = Cylinder(Frame(Vec3(SMALL, 0.0, 0.0), Vec3.X, Vec3.Z), SMALL)
    private val big = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), BIG)

    @Test
    fun theyMeetInTwoLoopsThroughTheirTouchingPoint() {
        val met = assertIs<SurfaceIntersection.Curves>(intersect(small, big, Tolerance.DEFAULT))
        assertEquals(2, met.curves.size, "the loops: ${met.curves}")
        val touch = Vec3(BIG, 0.0, 0.0)
        met.curves.forEach { curve ->
            val loop = assertIs<TouchingBranch>(curve)
            assertTrue(
                loop.point(0.0).distanceTo(touch) <= 1e-9 && loop.point(loop.span).distanceTo(touch) <= 1e-9,
                "a loop from and to the point",
            )
            (1 until 16).map { loop.point(loop.span * it / 16) }.forEach { p ->
                assertTrue(abs(small.signedDistance(p)) <= 1e-6 && abs(big.signedDistance(p)) <= 1e-6, "$p lies on both")
            }
        }
    }

    /**
     * The rod through the cylinder: what of it lies inside, by Simpson's rule round the rod's section, at x = r - r cos t:
     * across the section at x the rod is 2 r sin t high, and the cylinder holds 2√(R² - x²) of its length, smooth in t.
     */
    private fun inside(): Double {
        val steps = 2000
        val h = PI / steps
        val at = { t: Double ->
            val x = SMALL - SMALL * cos(t)
            2 * SMALL * sin(t) * 2 * sqrt(maxOf(0.0, BIG * BIG - x * x)) * SMALL * sin(t)
        }
        return (0..steps).sumOf { i ->
            at(i * h) * if (i == 0 || i == steps) {
                1.0
            } else if (i % 2 == 1) {
                4.0
            } else {
                2.0
            }
        } * h / 3
    }

    @Test
    fun theRodIsCutFromTheCylinderAndKept() {
        val cylinder = Solids.cylinder(BIG, HEIGHT, "cylinder", Frame(Vec3(0.0, 0.0, -HEIGHT / 2), Vec3.X, Vec3.Y)).orThrow()
        val rod = Solids.cylinder(SMALL, ROD, "rod", Frame(Vec3(SMALL, ROD / 2, 0.0), Vec3.X, Vec3.Z)).orThrow()
        val made = BooleanKind.entries.associateWith { kind ->
            Booleans.apply(kind, cylinder, rod).let { assertIs<Outcome.Done<Body>>(it, "$kind: $it") }.value.properties.volume
        }
        val whole = PI * BIG * BIG * HEIGHT
        val shared = inside()
        assertTrue(
            abs(made.getValue(BooleanKind.INTERSECTION) - shared) <= shared * 1e-9,
            "inside: ${made[BooleanKind.INTERSECTION]}, $shared",
        )
        assertTrue(abs(made.getValue(BooleanKind.SUBTRACTION) - (whole - shared)) <= whole * 1e-7, "left: ${made[BooleanKind.SUBTRACTION]}")
        val rodWhole = PI * SMALL * SMALL * ROD
        assertTrue(
            abs(made.getValue(BooleanKind.UNION) - (whole + rodWhole - shared)) <= whole * 1e-7,
            "together: ${made[BooleanKind.UNION]}",
        )
    }
}
