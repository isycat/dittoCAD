package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A rim's fillet and the rounding of an upright it runs past both touch the side between them, so they touch each
 * other at one point, and the crease between them leaves that point four ways (regression case 376). Whether the two
 * cylinders were found to touch turned on the last digits of their places: rounding leaves one a little way inside the
 * other as often as not, by 1e-13 mm or so, and they were then taken to cross, in two curves 6e-7 mm apart that no
 * tracing can follow. Of rim fillets one and a half times their uprights' radius, 16 of 60 sizes were refused so on a
 * hexagon, a parallelogram and a triangle. The uprights here stand as those do, at any angle to the rim, about axes
 * away from the origin; the rim's cylinder is moved off the side by what rounding might, either way.
 */
class GrazingCylindersTest {
    private val tolerance = Tolerance.DEFAULT

    /** The side both cylinders touch is y = 0; the top is at this height. */
    private val top = 20.0

    /** An upright of radius [r] touching the side along the line x = [at]. */
    private fun upright(r: Double, at: Double) = Cylinder(Frame(Vec3(at, r, 0.0), Vec3.X, Vec3.Y), r)

    /** A rim's fillet of radius [size] under the top, touching the side but for [off], into it where that is negative. */
    private fun rim(size: Double, off: Double) = Cylinder(Frame(Vec3(-35.0, size + off, top - size), Vec3.Y, Vec3.Z), size)

    private fun curves(a: Cylinder, b: Cylinder): SurfaceIntersection.Curves {
        val met = intersect(a, b, tolerance)
        assertTrue(met is SurfaceIntersection.Curves, "the cylinders' curves are found: $met")
        return met
    }

    /** Points all along [curve], and crowded towards both its ends, where a branch leaves a touching point. */
    private fun along(curve: Curve): List<Vec3> {
        val span = when (curve) {
            is TouchingBranch -> curve.span
            is IntersectionCurve -> curve.period ?: curve.knots.last()
            else -> error("no span known for $curve")
        }
        val even = (0..EVEN).map { span * it / EVEN }
        val crowded = (1..CROWDED).flatMap { k -> (span / (1 shl k)).let { listOf(it * 1e-6, span - it * 1e-6) } }
        return (even + crowded).map(curve::point)
    }

    /**
     * Sixty pairs: uprights of 0.2 to 4 mm with a rim half as large again, made to touch, and with the rim 1e-13 mm
     * into the upright and as far off it, where rounding puts it. Each pair touches at the one point of the side's line
     * the rim's radius under the top, and its curve leaves that point as two loops, every point of them on both
     * cylinders.
     */
    @Test
    fun cylindersMadeToTouchDoSoHoweverRoundingLeftThem() {
        val cases = (1..20).flatMap { i -> listOf(0.0, -1e-13, 1e-13).map { off -> i * 0.2 to off } }
        cases.forEach { (r, off) ->
            val at = 7.3 + r
            val (a, b) = upright(r, at) to rim(1.5 * r, off)
            val met = curves(a, b)
            val what = "uprights of $r, the rim $off off the side"
            assertEquals(1, met.crossings.size, "$what: one touching point")
            assertNear(Vec3(at, 0.0, top - 1.5 * r), met.crossings.single(), absolute = TOUCH, what = what)
            assertEquals(2, met.curves.size, "$what: two loops through the point")
            met.curves.flatMap(::along).forEach { p ->
                assertTrue(abs(a.signedDistance(p)) <= tolerance.linear, "$what: $p lies on the upright")
                assertTrue(abs(b.signedDistance(p)) <= tolerance.linear, "$what: $p lies on the rim's fillet")
            }
        }
        assertEquals(CASES, cases.size, "the pairs tried")
    }

    /**
     * Cylinders nearer one another than the tolerance touch, whichever side of touching they lie: a rim 3e-8 mm into
     * the upright as one 3e-8 mm off it. The curve through the point lies on the first and within that of the second.
     * A hundred times the tolerance in, they cross in two curves round the upright, one above the other; as far off,
     * in one curve that turns back either side of the gap.
     */
    @Test
    fun aTouchIsToldByHowFarTheSurfacesAreApartAndNotBySide() {
        val (r, at) = 2.0 to 9.3
        listOf(-3e-8, 3e-8).forEach { off ->
            val (a, b) = upright(r, at) to rim(1.5 * r, off)
            val met = curves(a, b)
            assertEquals(1, met.crossings.size, "$off off: one touching point")
            met.curves.flatMap(::along).forEach { p ->
                assertTrue(abs(a.signedDistance(p)) <= tolerance.linear, "$off off: $p lies on the upright")
                assertTrue(abs(b.signedDistance(p)) <= tolerance.linear, "$off off: $p lies on the rim's fillet")
            }
        }
        listOf(-1e-5 to 2, 1e-5 to 1).forEach { (off, branches) ->
            val met = curves(upright(r, at), rim(1.5 * r, off))
            assertEquals(0, met.crossings.size, "$off off: no touching point")
            assertEquals(branches, met.curves.size, "$off off: the curves")
            assertTrue(met.curves.all { it is IntersectionCurve }, "$off off: each a plain branch")
        }
    }

    /**
     * Two crossed cylinders a loose file leaves 0.0015 mm into each other, within its own tolerance: they come together at
     * no point, and are met in the curve they cross in, narrow where they graze. Taken to touch there, no branch could be
     * followed from the point, and a fillet running into the round failed.
     */
    @Test
    fun cylindersALooseToleranceTakesToTouchAreMetWhereTheyCross() {
        val wide = Cylinder(Frame(Vec3(25.0, 15.0, -14.998476719560925), -Vec3.Z, Vec3.X), 10.0)
        val thin = Cylinder(Frame(Vec3(-57.5, -1.3, -24.5), -Vec3.Y, -Vec3.Z), 0.5)
        val met = intersect(wide, thin, Tolerance(linear = 0.0015681860277834136))
        assertTrue(met is SurfaceIntersection.Curves, "the cylinders' curves are found: $met")
        assertTrue(met.curves.isNotEmpty())
        met.curves.flatMap(::along).forEach { p ->
            assertTrue(abs(wide.signedDistance(p)) <= tolerance.linear, "$p lies on the round")
            assertTrue(abs(thin.signedDistance(p)) <= tolerance.linear, "$p lies on the fillet")
        }
    }

    /**
     * Where the crease reaches the top it touches it: the rim's fillet runs smoothly into the top there. The upper of
     * the two loops stops where the fillet's line on the top meets the upright, either side of it, points known in
     * closed form, and each stop is put there as
     * closely as a crossing is: within 1e-10 mm, not the 1.4e-7 mm that left the crease's end beside the corner the
     * top's own edges came to ("the cut across r ends inside it").
     */
    @Test
    fun aCreaseStopsWhereItTouchesTheTop() {
        val plane = Plane(Frame(Vec3(0.0, 0.0, top), Vec3.X, Vec3.Y))
        val stops = (1..20).sumOf { i ->
            val r = i * 0.2
            val at = 7.3 + r
            val reach = sqrt(r * r - 0.25 * r * r)
            val expected = listOf(Vec3(at - reach, 1.5 * r, top), Vec3(at + reach, 1.5 * r, top))
            val found = curves(upright(r, at), rim(1.5 * r, 0.0)).curves.flatMap { curve ->
                curveSurfaceContact(curve, 0.0, (curve as TouchingBranch).span, plane, tolerance).parameters.map(curve::point)
            }
            assertEquals(2, found.size, "uprights of $r: the upper loop touches the top twice, the lower never")
            expected.forEach { e -> assertTrue(found.any { it.distanceTo(e) <= PLACED }, "uprights of $r: a stop at $e among $found") }
            found.size
        }
        assertEquals(STOPS, stops, "the stops found")
    }

    /**
     * The same of a circle: an upright's top circle touches the rim's fillet of the next side where the fillet's line
     * on the top crosses it, and its two corners there are placed as closely.
     */
    @Test
    fun aCircleInAPlaneThatTouchesACylinderMeetsItWhereItCrossesTheLineOfTouch() {
        val stops = (1..20).sumOf { i ->
            val r = i * 0.2
            val at = 7.3 + r
            val circle = Circle(Frame(Vec3(at, r, top), Vec3.X, Vec3.Y), r)
            val reach = sqrt(r * r - 0.25 * r * r)
            val expected = listOf(Vec3(at + reach, 1.5 * r, top), Vec3(at - reach, 1.5 * r, top))
            val found = curveSurfaceContact(circle, 0.0, 2 * PI, rim(1.5 * r, 0.0), tolerance).parameters.map(circle::point)
            assertEquals(2, found.size, "a circle of $r: two touches")
            found.zip(expected).forEach { (p, e) -> assertTrue(p.distanceTo(e) <= PLACED, "a circle of $r: $p is $e") }
            found.size
        }
        assertEquals(STOPS, stops, "the stops found")
    }

    private companion object {
        const val EVEN = 64
        const val CROWDED = 30
        const val CASES = 60
        const val STOPS = 40

        /** How near its closed form a touching root is placed. */
        const val PLACED = 1e-10

        /** How near the side's line the touching point is placed: where the lines of the upright come nearest the rim's fillet. */
        const val TOUCH = 1e-9
    }
}
