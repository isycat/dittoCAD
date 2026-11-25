package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.rootsOfRate
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Curves where surfaces meet with no conic closed form, checked against answers integrated independently of the kernel. */
class IntersectionTest {
    private val tolerance = Tolerance.DEFAULT

    private fun branches(a: dittocad.kernel.geometry.Surface, b: dittocad.kernel.geometry.Surface, region: Aabb? = null) =
        assertIs<SurfaceIntersection.Curves>(intersect(a, b, tolerance, region)).curves.map { assertIs<IntersectionCurve>(it) }

    private fun assertOnBoth(curve: IntersectionCurve) {
        val span = curve.period ?: curve.knots.last()
        for (t in (0 until 40).map { span * it / 40 }) {
            val p = curve.point(t)
            assertTrue(abs(curve.first.signedDistance(p)) < 1e-11, "off the first surface by ${curve.first.signedDistance(p)}")
            assertTrue(abs(curve.second.signedDistance(p)) < 1e-11, "off the second surface by ${curve.second.signedDistance(p)}")
            assertTrue(curve.point(curve.parameter(p)).distanceTo(p) < 1e-9, "a point's parameter gives the point back")
        }
        assertTrue(curve.errorBound < 0.05, "error bound ${curve.errorBound}")
    }

    /** Simpson's rule on a smooth integrand. */
    private fun simpson(from: Double, to: Double, steps: Int = 4000, f: (Double) -> Double): Double {
        val h = (to - from) / steps
        return (0..steps).sumOf { i ->
            f(from + h * i) * if (i == 0 || i == steps) {
                1.0
            } else if (i % 2 == 1) {
                4.0
            } else {
                2.0
            }
        } * h / 3
    }

    /** Two cylinders, radius [big] along z and [small] along x at height... offset [offset] along y: ∫ 4√(R² - y²)√(r² - (y - d)²) dy, y = d + r sin φ. */
    private fun crossedVolume(big: Double, small: Double, offset: Double) = simpson(-PI / 2, PI / 2) { phi ->
        val y = offset + small * sin(phi)
        4 * sqrt(big * big - y * y) * small * cos(phi) * small * cos(phi)
    }

    private fun along(radius: Double, length: Double, name: String) =
        cylinder(radius, length, Frame(Vec3(0.0, 0.0, -length / 2), Vec3.X, Vec3.Y), name)

    private fun across(radius: Double, from: Double, to: Double, offset: Double = 0.0, name: String = "b") =
        cylinder(radius, to - from, Frame.fromZ(Vec3(from, offset, 0.0), Vec3.X, Vec3.Y), name)

    @Test
    fun aSmallCylinderPiercesALargeOneInTwoLoopsAndCirclesItTwiceSeenFromTheOtherSide() {
        val big = Cylinder(Frame.WORLD, 10.0)
        val small = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.X, Vec3.Y), 4.0)
        val loops = branches(big, small)
        assertEquals(2, loops.size, "one loop where the small cylinder enters, one where it leaves")
        loops.forEach(::assertOnBoth)
        assertEquals(setOf(1.0, -1.0), loops.map { kotlin.math.sign(it.point(0.0).x) }.toSet())
        val rings = branches(small, big)
        assertEquals(2, rings.size, "seen along the small cylinder's lines, each meeting circles it")
        rings.forEach(::assertOnBoth)
    }

    @Test
    fun crossedCylindersOfUnequalRadiiShareTheirIntegratedVolume() {
        val (big, small) = 10.0 to 4.0
        val shared = Booleans.intersect(along(big, 40.0, "a"), across(small, -20.0, 20.0)).orThrow()
        assertNear(crossedVolume(big, small, 0.0), checkedProperties(shared).volume, what = "8 ∫ √((R² - y²)(r² - y²)) dy")
    }

    @Test
    fun aTeeAndACrossOfUnequalPipesUnite() {
        val (big, small, length, reach) = listOf(10.0, 4.0, 40.0, 25.0)
        val main = along(big, length, "a")
        val core = crossedVolume(big, small, 0.0)
        val tee = Booleans.union(main, across(small, 0.0, reach)).orThrow()
        assertNear(PI * big * big * length + PI * small * small * reach - core / 2, checkedProperties(tee).volume, what = "tee")
        val cross = Booleans.union(main, across(small, -reach, reach)).orThrow()
        assertNear(PI * big * big * length + PI * small * small * 2 * reach - core, checkedProperties(cross).volume, what = "cross")
        val drilled = Booleans.subtract(main, across(small, -reach, reach)).orThrow()
        assertNear(PI * big * big * length - core, checkedProperties(drilled).volume, what = "a pipe drilled across")
    }

    @Test
    fun cylindersCrossingOffCentreShareTheirIntegratedVolume() {
        val (big, small, offset) = Triple(10.0, 3.0, 4.5)
        val shared = Booleans.intersect(along(big, 40.0, "a"), across(small, -20.0, 20.0, offset)).orThrow()
        assertNear(crossedVolume(big, small, offset), checkedProperties(shared).volume, what = "an off-centre crossing")
    }

    /** Equal cylinders whose axes meet at angle α share 16 r³ / (3 sin α). */
    @Test
    fun steinmetzSolidsAtAnAngle() {
        val r = 5.0
        for (angle in listOf(PI / 2, PI / 3, 1.0)) {
            val tilted =
                cylinder(r, 60.0, Frame.fromZ(Vec3(-30.0 * cos(angle), -30.0 * sin(angle), 0.0), Vec3(cos(angle), sin(angle), 0.0)), "b")
            val shared = Booleans.intersect(across(r, -30.0, 30.0, name = "a"), tilted).orThrow()
            assertNear(16 * r * r * r / (3 * sin(angle)), checkedProperties(shared).volume, what = "16 r³ / (3 sin α) at $angle")
        }
    }

    /** A cylinder within a sphere's outline meets it in two rings; one reaching past it, in one loop round the far side. */
    @Test
    fun aCylinderOffASpheresCentreMeetsItInRingsOrALoop() {
        val ball = Sphere(Frame.WORLD, 10.0)
        val inside = Cylinder(Frame(Vec3(4.0, 0.0, 0.0), Vec3.X, Vec3.Y), 3.0)
        val rings = branches(inside, ball)
        assertEquals(2, rings.size)
        rings.forEach(::assertOnBoth)
        val reaching = Cylinder(Frame(Vec3(8.0, 0.0, 0.0), Vec3.X, Vec3.Y), 3.0)
        val loop = branches(reaching, ball).single()
        assertOnBoth(loop)
        assertTrue((0..20).all { loop.point(loop.period!! * it / 20).x < 8.0 + 3.0 * 27.0 / 48.0 + 1e-9 }, "only where 27 - 48 cos θ ≥ 0")
    }

    /** The area of the disc of radius [rho] at height [z] on the side `n·p ≤ c` of a plane. */
    private fun segment(rho: Double, z: Double, normal: Vec3, level: Double): Double {
        val reach = (level - normal.z * z) / sqrt(normal.x * normal.x + normal.y * normal.y)
        return when {
            reach >= rho -> PI * rho * rho
            reach <= -rho -> 0.0
            else -> rho * rho * acos(-reach / rho) + reach * sqrt(rho * rho - reach * reach)
        }
    }

    /** A solid of revolution of profile radius ρ(z) about z, cut by the half-space n·p ≤ c: ∫ segment areas over z. */
    private fun cutRevolution(profile: (Double) -> Double, from: Double, to: Double, normal: Vec3, level: Double): Double =
        simpson(from, to) { z -> segment(profile(z), z, normal, level) }

    @Test
    fun aChamferedDiscCutAtASlantMeetsItsConeInAnEllipse() {
        val (radius, height, d) = Triple(10.0, 5.0, 1.5)
        val disc = cylinder(radius, height)
        val chamfered = Blends.chamfer(
            disc,
            Blends.edgesBetween(disc, FaceName("cylinder.top"), FaceName("cylinder.side0")),
            d,
            "c",
        ).orThrow()
        val tilt = 0.5
        val normal = Vec3(sin(tilt), 0.0, cos(tilt))
        val level = 4.0
        val cutter = box(40.0, 40.0, 20.0, Vec3(-20.0, -20.0, 0.0), "cut")
            .transformed(Transform.translation(normal * level) after Transform.rotation(Vec3.Y, tilt))
        val cut = Booleans.subtract(chamfered, cutter).orThrow()
        val profile = { z: Double -> if (z <= height - d) radius else radius - (z - (height - d)) }
        assertNear(
            cutRevolution(profile, 0.0, height, normal, level),
            checkedProperties(cut).volume,
            relative = 1e-8,
            what = "a slanted cut",
        )
        assertTrue(cut.edges.any { it.curve is Ellipse }, "the plane meets the cone in an ellipse, by formula")
    }

    @Test
    fun aFilletedDiscCutAtASlantMeetsItsTorusInATracedCurve() {
        val (radius, height, r) = Triple(10.0, 5.0, 2.0)
        val disc = cylinder(radius, height)
        val filleted = Blends.fillet(
            disc,
            Blends.edgesBetween(disc, FaceName("cylinder.top"), FaceName("cylinder.side0")),
            r,
            "f",
        ).orThrow()
        val tilt = 0.4
        val normal = Vec3(sin(tilt), 0.0, cos(tilt))
        val level = 4.2
        val cutter = box(40.0, 40.0, 20.0, Vec3(-20.0, -20.0, 0.0), "cut")
            .transformed(Transform.translation(normal * level) after Transform.rotation(Vec3.Y, tilt))
        val cut = Booleans.subtract(filleted, cutter).orThrow()
        // Below the fillet the profile is the disc's radius; on it z = h - r + r sin φ, so ρ = R - r + r cos φ has no infinite slope.
        val straight = cutRevolution({ radius }, 0.0, height - r, normal, level)
        val round = simpson(0.0, PI / 2) { phi ->
            segment(radius - r + r * cos(phi), height - r + r * sin(phi), normal, level) * r *
                cos(phi)
        }
        assertNear(straight + round, checkedProperties(cut).volume, relative = 1e-8, what = "a slanted cut")
        assertTrue(cut.faces.any { it.surface is Torus && it.edges.any { edge -> edge.curve is IntersectionCurve } })
        val mesh = Tessellator().mesh(cut).orThrow()
        val meshVolume = mesh.faces.sumOf { face ->
            (face.triangles.indices step 3).sumOf { t ->
                val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
                (p dot (q cross w)) / 6
            }
        }
        assertTrue(abs(meshVolume / checkedProperties(cut).volume - 1) < 2e-3, "mesh volume $meshVolume")
    }

    @Test
    fun aPlaneCutsATorusAtASlantInTracedBranches() {
        val torus = Torus(Frame.WORLD, 10.0, 3.0)
        val plane = Plane(Frame.fromZ(Vec3(0.0, 0.0, 0.5), Vec3(-0.05, 0.0, 1.0)))
        val curves = branches(plane, torus, Aabb(Vec3(-14.0, -14.0, -4.0), Vec3(14.0, 14.0, 4.0)))
        assertEquals(2, curves.size, "inner and outer rings")
        curves.forEach(::assertOnBoth)
    }

    /**
     * A cylinder of radius 5 inside one of radius 10, touching it at one point: the curve they share is a figure of eight
     * crossing itself there. Each lobe leaves the touching point along a null direction of the difference of the two
     * surfaces' curvatures and comes back along the other; every point, near the crossing too, lies on both cylinders, and
     * the two share the integrated volume.
     */
    @Test
    fun cylindersTouchingInsideMeetInTwoLobesThroughTheTouchingPoint() {
        val outer = Cylinder(Frame.WORLD, 10.0)
        val inner = Cylinder(Frame.fromZ(Vec3(0.0, 5.0, 0.0), Vec3.X, Vec3.Y), 5.0)
        val lobes = assertIs<SurfaceIntersection.Curves>(intersect(outer, inner, tolerance)).curves.map { assertIs<TouchingBranch>(it) }
        assertEquals(2, lobes.size, "one lobe each side of the touching point")
        for (lobe in lobes) {
            for (t in (0..200).map { lobe.span * it / 200 }) {
                val p = lobe.point(t)
                assertTrue(abs(outer.signedDistance(p)) < 1e-10 && abs(inner.signedDistance(p)) < 1e-10, "off a cylinder at $t: $p")
            }
            assertTrue(
                lobe.point(0.0).distanceTo(Vec3(0.0, 10.0, 0.0)) < 1e-9 && lobe.point(lobe.span).distanceTo(Vec3(0.0, 10.0, 0.0)) < 1e-9,
            )
        }
        val shared = Booleans.intersect(along(10.0, 40.0, "a"), across(5.0, -20.0, 20.0, 5.0)).orThrow()
        assertNear(crossedVolume(10.0, 5.0, 5.0), checkedProperties(shared).volume, relative = 1e-8, what = "cylinders touching inside")
    }

    /**
     * A plane parallel to a torus's axis, through its inner equator, touches it there where the torus is a saddle: the
     * certified cover finds the touching point where its cells stop separating the normals, and the curve they share is
     * two lobes crossing there, each on both surfaces right up to it.
     */
    @Test
    fun aPlaneTouchingATorusOnItsInnerEquatorMeetsItInTwoLobes() {
        val torus = Torus(Frame.WORLD, 8.0, 2.0)
        val plane = Plane(Frame.fromZ(Vec3(6.0, 0.0, 0.0), Vec3.X))
        val region = Aabb(Vec3(-11.0, -11.0, -3.0), Vec3(11.0, 11.0, 3.0))
        val found = assertIs<SurfaceIntersection.Curves>(intersect(plane, torus, tolerance, region))
        assertEquals(listOf(Vec3(6.0, 0.0, 0.0)), found.crossings.map { p -> Vec3(6.0, 0.0, 0.0).takeIf { p.distanceTo(it) < 1e-9 } ?: p })
        val lobes = found.curves.map { assertIs<TouchingBranch>(it) }
        assertEquals(2, lobes.size, "one lobe each side of the touching point")
        for (lobe in lobes) {
            for (t in (0..200).map { lobe.span * it / 200 }) {
                val p = lobe.point(t)
                assertTrue(abs(plane.signedDistance(p)) < 1e-10 && abs(torus.signedDistance(p)) < 1e-10, "off a surface at $t: $p")
            }
        }
    }

    /**
     * A disc with a filleted top rim, with everything past x = 6 cut away: the cutting plane touches the fillet's torus at
     * its inner equator, inside the fillet face's box though off the face. The volume is the disc's segments integrated
     * up its height, the fillet part by its angle so the profile has no infinite slope.
     */
    @Test
    fun aFilletedDiscCutThroughItsTorussInnerEquatorKeepsItsIntegratedVolume() {
        val (radius, height, r, level) = listOf(10.0, 5.0, 2.0, 6.0)
        val disc = cylinder(radius, height)
        val filleted = Blends.fillet(
            disc,
            Blends.edgesBetween(disc, FaceName("cylinder.top"), FaceName("cylinder.side0")),
            r,
            "f",
        ).orThrow()
        val cut = Booleans.subtract(filleted, box(20.0, 40.0, 20.0, Vec3(level, -20.0, -5.0), "cut")).orThrow()
        val straight = cutRevolution({ radius }, 0.0, height - r, Vec3.X, level)
        val round = simpson(0.0, PI / 2) { phi ->
            segment(radius - r + r * cos(phi), height - r + r * sin(phi), Vec3.X, level) * r * cos(phi)
        }
        assertNear(straight + round, checkedProperties(cut).volume, relative = 1e-8, what = "a cut touching the fillet's torus")
    }

    /**
     * A straight section curve across a surface that bends, as a ruling of an extruded B-spline: its tangent's share along
     * an axis square to it is rounding all along, while the bound on its turn is large. Its extent is found in a few
     * evaluations, where halving down to the bound's last millionth took a million.
     */
    @Test
    fun aSpanSquareToTheAxisAllAlongIsNotHalvedWithoutEnd() {
        var asked = 0
        val rounding = { t: Double ->
            asked++
            sin(t * 1e6) * 1e-14
        }
        val roots = rootsOfRate(0.0 to rounding(0.0), 1.0 to rounding(1.0), 1.0, rate = rounding)
        assertTrue(asked < 10, "the rate was asked $asked times")
        assertTrue(roots.all { it in 0.0..1.0 }, "its candidates $roots lie on the span")
        // A rate that crosses nothing within the span is found as ever.
        val crossing = rootsOfRate(0.0 to -0.3, 1.0 to 0.7, 1.0) { t -> t - 0.3 }
        assertEquals(1, crossing.size)
        assertNear(0.3, crossing.single(), 1e-6, "the root")
    }

    /**
     * A run-on line of a trace stepped in microns, all but square to an axis, its rate a few millionths all along and the
     * bound on its turn far larger: along a few microns the coordinate strays by picometres, and the span is taken as
     * flat in a few hundred evaluations, where halving to the bound's millionth took sixteen thousand. A span whose rate
     * changes sign keeps a candidate in it.
     */
    @Test
    fun aShortSpanThatCannotStrayMoreThanAPicometreIsFlat() {
        var asked = 0
        val slight = { t: Double ->
            asked++
            -2.7e-6 + 1e-9 * t
        }
        val length = 1.6e-3
        assertEquals(emptyList(), rootsOfRate(0.0 to slight(0.0), length to slight(length), 0.05, length, rate = slight))
        assertTrue(asked < 1000, "the rate was asked $asked times")
        val crossing = { t: Double -> t - length / 3 }
        val roots = rootsOfRate(0.0 to crossing(0.0), length to crossing(length), 0.05, length, rate = crossing)
        assertEquals(1, roots.size)
        assertNear(length / 3, roots.single(), length, "the candidate")
    }

    /**
     * A point off a traced curve, as far out as a fillet's ball's contact lies from its centre's path, comes back to the
     * parameter it was set off from: the steps towards it count how the curve bends, which a step along the tangent
     * alone closes in on by a fixed share and never reaches.
     */
    @Test
    fun aPointOffABendingTracedCurveComesBackToItsParameter() {
        val loops = branches(Cylinder(Frame.WORLD, 5.0), Cylinder(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), 4.0))
        assertEquals(2, loops.size)
        loops.forEach { curve ->
            val span = checkNotNull(curve.period)
            for (t in (0 until 40).map { span * (it + 0.37) / 40 }) {
                val on = curve.point(t)
                val out = curve.first.gradient(on).normalized()
                val back = curve.point(curve.parameter(on + out * 3.0))
                assertTrue(back.distanceTo(on) < 1e-9, "at $t the point came back ${back.distanceTo(on)} off")
            }
        }
    }
}
