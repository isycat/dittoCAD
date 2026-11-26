package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.keepsToOneSideOf
import dittocad.kernel.geometry.liesOn
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A file writes a shaft's round wall as a B-spline that lies on a cylinder to the file's accuracy, and a part seated on
 * it as the cylinder itself: the two are one surface, met over the whole wall. Searched for a curve where they cross,
 * cells shrank all over the wall until refused as too intricate (an RC buggy's half-shafts in their hex drives).
 */
class SplineOnAQuadricTest {
    @Test
    fun aSplineWallOnACylinderIsOneSurfaceWithIt() {
        val wall = wall(RADIUS + OFF)
        val cylinder = Cylinder(Frame.WORLD, RADIUS)
        val region = Aabb(Vec3(-RADIUS, -RADIUS, 0.0), Vec3(RADIUS, RADIUS, HEIGHT)).grown(1.0)
        assertEquals(SurfaceIntersection.Coincident, intersect(wall, cylinder, FILE, region, FILE.linear), "the wall lies on the cylinder")
        assertEquals(SurfaceIntersection.Coincident, intersect(cylinder, wall, FILE, region, FILE.linear), "the cylinder holds the wall")
    }

    @Test
    fun aSplineWallOffACylinderIsNotOneSurfaceWithIt() {
        val cylinder = Cylinder(Frame.WORLD, RADIUS)
        assertFalse(wall(RADIUS + 2 * FILE.linear).liesOn(cylinder, FILE), "the wall lies off the cylinder")
        assertFalse(wall(RADIUS + OFF).liesOn(cylinder, Tolerance.DEFAULT), "finer than the wall's fit")
    }

    @Test
    fun aFlatSplineOnAPlaneAndARoundOneOnABallAreOneSurfaceWithThem() {
        val sheet = BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(listOf(Vec3(0.0, 0.0, OFF), Vec3(0.0, 5.0, -OFF)), listOf(Vec3(5.0, 0.0, -OFF), Vec3(5.0, 5.0, OFF))),
        )
        assertTrue(sheet.liesOn(Plane(Frame.WORLD), FILE), "the sheet lies on the plane")
        // A sphere's octant as a rational B-spline: a quarter circle swept round a quarter turn.
        val half = 1.0 / sqrt(2.0)
        val r = RADIUS + OFF
        val octant = BSplineSurface(
            2,
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(
                listOf(Vec3(r, 0.0, 0.0), Vec3(r, r, 0.0), Vec3(0.0, r, 0.0)),
                listOf(Vec3(r, 0.0, r), Vec3(r, r, r), Vec3(0.0, r, r)),
                listOf(Vec3(0.0, 0.0, r), Vec3(0.0, 0.0, r), Vec3(0.0, 0.0, r)),
            ),
            listOf(listOf(1.0, half, 1.0), listOf(half, 0.5, half), listOf(1.0, half, 1.0)),
        )
        assertTrue(octant.liesOn(Sphere(Frame.WORLD, RADIUS), FILE), "the octant lies on the ball")
        assertFalse(octant.liesOn(Sphere(Frame.WORLD, RADIUS - 2 * FILE.linear), FILE), "off a smaller ball")
    }

    /** A shaft whose wall is a B-spline 0.05 microns out from a cylinder, seated in a hole that is the cylinder: they share the shaft. */
    @Test
    fun aShaftWithASplineWallSeatedInItsHoleSharesTheShaft() {
        val outline = Profile(ProfileLoop.Path(Vec2(RADIUS + OFF, 0.0), arcs(RADIUS + OFF)))
        val shaft = Solids.extrude(outline, Frame.WORLD, HEIGHT, "shaft").orThrow()
        val hole = Solids.cylinder(RADIUS, HEIGHT + 2.0, "hole", Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y)).orThrow()
        val shared = when (val met = Booleans.intersect(shaft, hole, FILE) { true }) {
            is Outcome.Done -> MassProperties.of(met.value).volume
            is Outcome.Failed -> fail("the shaft in its hole refused: ${met.failure}")
            null -> fail("stopped")
        }
        val whole = PI * RADIUS * RADIUS * HEIGHT
        // The shaft lies within the file's accuracy of the hole's wall: what they share is the shaft to within that wall's width.
        assertTrue(abs(shared - whole) <= 2 * PI * RADIUS * HEIGHT * FILE.linear, "they share the shaft: $shared of $whole")
    }

    /**
     * A round from a floor up to a wall, a rational B-spline resting on the floor along its low side: it touches the
     * floor's plane there and crosses it nowhere, found without a search along the line it rests on. A plane through it
     * higher up crosses it.
     */
    @Test
    fun aRoundRestingOnItsFloorTouchesItAndCrossesNothing() {
        val quarter = listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, RADIUS, 0.0), Vec3(0.0, RADIUS, RADIUS))
        val along = listOf(Vec3.ZERO, Vec3(HEIGHT, 0.0, 0.0))
        val half = 1.0 / sqrt(2.0)
        val round = BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            quarter.map { at -> along.map { it + at } },
            listOf(1.0, half, 1.0).map { w -> List(along.size) { w } },
        )
        val region = Aabb(Vec3(0.0, 0.0, 0.0), Vec3(HEIGHT, RADIUS, RADIUS)).grown(1.0)
        listOf(FILE, Tolerance.DEFAULT).forEach { tolerance ->
            val floor = intersect(round, Plane(Frame.WORLD), tolerance, region, tolerance.linear)
            val rests = floor is SurfaceIntersection.Curves && floor.curves.isEmpty()
            assertTrue(rests, "at ${tolerance.linear} the round rests on its floor: $floor")
        }
        val across = Plane(Frame(Vec3(0.0, 0.0, RADIUS / 2), Vec3.X, Vec3.Y))
        assertFalse(round.keepsToOneSideOf(across, FILE), "a plane halfway up crosses the round")
        val crossing = intersect(round, across, FILE, region, FILE.linear)
        assertTrue(crossing is SurfaceIntersection.Curves && crossing.curves.isNotEmpty(), "and meets it in a line: $crossing")
    }

    /**
     * Faces on a B-spline may reach past its border, where it runs on along its slope: a wall on a cylinder, and a flat
     * sheet on a plane, carried on a hundredth past their borders, still lie on them (a crankshaft's web against its
     * case, its face reaching that far past the sheet it is written on).
     */
    @Test
    fun aSplineOnAQuadricLiesOnItPastItsBorder() {
        val reach = 1e-2
        val region = Aabb(Vec3(-RADIUS, -RADIUS, 0.0), Vec3(RADIUS, RADIUS, HEIGHT)).grown(1.0)
        val met = intersect(wall(RADIUS + OFF), Cylinder(Frame.WORLD, RADIUS), FILE, region, FILE.linear + reach)
        assertEquals(SurfaceIntersection.Coincident, met, "the wall carried on lies on the cylinder")
        val sheet = BSplineSurface(
            3,
            1,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 1.0, 2.0, 5.0).map { x -> listOf(Vec3(x, 0.0, OFF), Vec3(x, 5.0, -OFF)) },
        )
        assertTrue(sheet.liesOn(Plane(Frame.WORLD), FILE, reach), "the sheet carried on lies on the plane")
    }

    /** A sheet that ends just above a plane, sloping down to it, keeps above it, but carried on past its border it crosses it. */
    @Test
    fun aSheetSlopingDownToAPlaneCrossesItPastItsBorder() {
        val rise = 2e-3
        val sheet = BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(listOf(Vec3(0.0, 0.0, rise), Vec3(0.0, 5.0, rise)), listOf(Vec3(5.0, 0.0, rise + 5.0), Vec3(5.0, 5.0, rise + 5.0))),
        )
        val floor = Plane(Frame.WORLD)
        assertTrue(sheet.keepsToOneSideOf(floor, FILE), "within its border the sheet keeps above the floor")
        assertFalse(sheet.keepsToOneSideOf(floor, FILE, 1e-2), "carried a hundredth on it reaches through the floor")
        assertTrue(sheet.keepsToOneSideOf(floor, FILE, 1e-3), "carried a thousandth on it stays above")
    }

    /** A wall as a file writes one: the circle of [radius] in eight cubic arcs, carried straight up [HEIGHT]. */
    private fun wall(radius: Double): BSplineSurface {
        val (knots, points) = circle(radius)
        return BSplineSurface(3, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), points.map { listOf(it, it + Vec3(0.0, 0.0, HEIGHT)) })
    }

    /** The circle of [radius] as one cubic B-spline of [ARCS] pieces, each a Bézier arc. */
    private fun circle(radius: Double): Pair<List<Double>, List<Vec3>> {
        val step = 2 * PI / ARCS
        val reach = 4.0 / 3.0 * tan(step / 4) * radius
        val at = { a: Double -> Vec3(radius * cos(a), radius * sin(a), 0.0) }
        val along = { a: Double -> Vec3(-sin(a), cos(a), 0.0) }
        val points = (0 until ARCS).flatMap { i ->
            val (a, b) = step * i to step * (i + 1)
            listOf(at(a), at(a) + along(a) * reach, at(b) - along(b) * reach)
        } + at(2 * PI)
        val knots = listOf(0.0) + (0..ARCS).flatMap { i -> List(3) { i.toDouble() } } + ARCS.toDouble()
        return knots to points
    }

    /** The circle of [radius] as [ARCS] profile pieces, each a cubic Bézier arc. */
    private fun arcs(radius: Double): List<Segment> {
        val (_, points) = circle(radius)
        return (0 until ARCS).map { i ->
            val piece = points.subList(3 * i, 3 * i + 4)
            Segment.CurveTo(Vec2(piece.last().x, piece.last().y), BSplineCurve(3, listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0), piece))
        }
    }

    private companion object {
        const val RADIUS = 3.0
        const val HEIGHT = 10.0

        /** How far out the wall's B-spline is written, a little more than the arcs part from a circle. */
        const val OFF = 5e-5

        /** A file's accuracy, its parts placed half a micron apart. */
        val FILE = Tolerance.DEFAULT.copy(linear = 5e-4, angular = 5e-7)
        const val ARCS = 8
    }
}
