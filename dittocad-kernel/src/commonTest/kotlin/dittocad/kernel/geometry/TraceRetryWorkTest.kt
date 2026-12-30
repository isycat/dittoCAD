package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.ValueTest
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TraceRetryWorkTest {
    @Test
    fun aRejectedOffsetStepIsNeverTriedAgainWhenItsMidpointRoundsBackToIt() {
        val x = 1.0.nextUp()
        val here = Vec2(x, 0.0)
        val next = Vec2(x.nextUp(), 0.0)
        assertEquals(next, (here + next) * 0.5)
        assertEquals(listOf(next), offsetTrials(here, next).take(2).toList())
        assertEquals(listOf(here), offsetTrials(next, here).take(2).toList())
        assertTrue(offsetTrials(here, here).none())
        val higher = next.copy(y = 1.0)
        assertEquals(listOf(higher, higher.copy(y = 0.5)), offsetTrials(here, higher).take(2).toList())
    }

    @Test
    fun halvingLargeFiniteParametersStaysBetweenTheEnds() {
        val high = Double.MAX_VALUE
        val low = high / 2
        val from = Vec2(low, -high)
        val whole = Vec2(high, -low)
        val middle = offsetTrials(from, whole).drop(1).first()
        assertTrue(middle.x > low && middle.x < high)
        assertTrue(middle.y > -high && middle.y < -low)
    }

    @Test
    fun aFootOnAnOffsetCylinderCanCrossTheParameterSeamInEitherDirection() {
        val base = Cylinder(Frame.WORLD, 10.0).written(Vec3(-10.0, 0.0, 0.0), 0.0, 20.0, outward = true)
        for (distance in listOf(-2.0, 2.0)) {
            val wall = OffsetSurface(base, distance)
            for (u in listOf(0.01, 0.99)) {
                val point = wall.point(Vec2(u, 0.5))
                val foot = wall.followed(point, Vec2(1.0 - u, 0.4))
                assertTrue(wall.point(foot).distanceTo(point) <= Tolerance.DEFAULT.linear)
            }
        }
    }

    @Test
    fun longerRejectedTrialsDoNotSearchTheOffsetsSharpestBend() {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val sides = listOf(-2.0, 2.0)
        val base = BSplineSurface(1, 1, knots, knots, sides.map { x -> sides.map { y -> Vec3(x, y, 0.0) } })
        val offset = OffsetSurface(base, 1.0)
        val meeting = Meeting(offset, Cylinder(Frame.WORLD, 1.0))
        fun firstStep(scale: Double): Pair<WalkedOut, Long> {
            val extent = Vec3(scale, scale, scale)
            val before = TracingWork.bendSearches
            val walk = Marcher(meeting, Aabb(-extent, extent)).walkOut(Vec3(1.0, 0.0, 1.0), Vec3.Y) { true }
            assertEquals(2, walk.points.size)
            return walk to (TracingWork.bendSearches - before)
        }
        val count = TracingWork.stepLengths
        val short = firstStep(8.0)
        val tried = TracingWork.stepLengths - count
        val long = firstStep(1_024.0)
        assertTrue(TracingWork.stepLengths - count > 2 * tried)
        assertEquals(short, long)
    }

    @Test
    fun theOffsetPredicateAgreesWithItsFullBoundAtAndBesideEachLimit() {
        val base = Cylinder(Frame.WORLD, 10.0).written(Vec3(-10.0, 0.0, 0.0), 0.0, 20.0, outward = true)
        for (distance in listOf(-2.0, 2.0)) {
            val wall = OffsetSurface(base, distance)
            for (p in listOf(Vec3(10.0 + distance, 0.0, 10.0), Vec3.ZERO)) {
                for (reach in listOf(0.1, 1.0, 10.0)) checkLimits(wall, p, reach)
            }
        }
    }

    private fun checkLimits(wall: OffsetSurface, p: Vec3, reach: Double) {
        val full = wall.bendBound(p, reach)
        for (limit in listOf(full.nextDown(), full, full.nextUp())) {
            val fits = ValueTest { it <= limit }
            assertEquals(fits.holds(full), wall.fitsAbout(p, reach, { 0.0 }, fits))
        }
    }

    @Test
    fun aCurvedPipesLevelTestMatchesFreshGradientsOnBothSidesOfTheLimit() {
        val pipe = Pipe(Circle(Frame.WORLD, 4.0), 1.0, Plane(Frame.WORLD), 0.0)
        val cylinder = Cylinder(Frame.fromZ(Vec3.X * 5.0, Vec3.Y), 1.0)
        val p = Vec3(4.5, 0.0, sqrt(0.75))
        for (meeting in listOf(Meeting(pipe, cylinder), Meeting(cylinder, pipe))) {
            val pair = assertNotNull(meeting.tubes)
            val here = OnSheets(p)
            for (length in listOf(0.01, 0.005)) {
                val level = assertNotNull(pair.at(p, length)).bendOfLevel
                val limit = PIECE_BEND * pair.crossingSine(meeting.first, p)
                val bend = limit / length - level
                assertTrue(bend > 0.0)
                for (trial in listOf(bend.nextDown(), bend, bend.nextUp())) {
                    val full = length * (trial + level) <= limit
                    assertEquals(full, meeting.mayStepOnLevel(here, length, trial, Double.POSITIVE_INFINITY))
                }
            }
        }
    }

    @Test
    fun theSameTubeCrossingServesEveryLengthAtOnePoint() {
        val pipe = Pipe(Line(Vec3.ZERO, Vec3.Z), 1.0, Plane(Frame.fromZ(Vec3.ZERO, Vec3.X)), 0.0)
        val cylinder = Cylinder(Frame(Vec3.X, Vec3.X, Vec3.Y), 1.0)
        val meeting = Meeting(pipe, cylinder)
        val tubes = assertNotNull(meeting.tubes)
        val p = Vec3(0.5, sqrt(0.75), 0.0)
        val here = OnSheets(p)
        meeting.crossingSine(here)
        val a = tubes.crossingSine(pipe, p)
        val b = tubes.crossingSine(cylinder, p)
        for (count in listOf(10, 1_000)) {
            val gradients = TracingWork.gradients
            var length = 1.0
            repeat(count) {
                val level = assertNotNull(tubes.at(p, length)).bendOfLevel
                val expected = length * (1.0 + level) <= PIECE_BEND * a || length * (1.0 + level) <= PIECE_BEND * b
                assertEquals(expected, meeting.mayStepOnLevel(here, length, 1.0, 1.0))
                length /= 2
            }
            assertEquals(0L, TracingWork.gradients - gradients)
        }
    }
}
