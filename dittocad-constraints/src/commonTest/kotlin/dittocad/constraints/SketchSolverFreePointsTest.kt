package dittocad.constraints

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The one sketch solver with free points, off the sketch's plane: each has a height to solve beside its x and y, and
 * the relations that mean something in space read it; flat points stay on the plane by having none.
 */
class SketchSolverFreePointsTest {
    private val solver = SketchSolver()

    private fun at(solution: SketchSolution, point: Int) =
        Vec3(solution.points[point].x, solution.points[point].y, solution.heights[point] ?: 0.0)

    private fun near(a: Vec3, b: Vec3, within: Double = 1e-6) = (a - b).length < within

    @Test
    fun aFreePointHeldAtADistanceFromAFlatOneTakesItInSpace() {
        // The origin, flat and fixed; a free point drawn up and out from it.
        val system = SketchSystem(
            listOf(Vec2(0.0, 0.0), Vec2(3.0, 4.0)),
            emptyList(),
            setOf(0),
            listOf(SketchRelation.Distance(0, 1, 26.0)),
            heights = mapOf(1 to 12.0),
        )
        val solved = assertIs<SketchSolution.Solved>(solver.solve(system))
        assertTrue(abs(at(solved, 1).length - 26.0) < 1e-6, "26 from the origin in space: ${at(solved, 1)}")
        assertTrue(at(solved, 1).z > 12.0, "it rose as well as spread: ${at(solved, 1)}")
        assertEquals(2, solved.freedom, "a point in space at one distance from a fixed one can still go two ways")
    }

    @Test
    fun aFreePointHasThreeWaysToGoAndAFlatOneTwo() {
        val system = SketchSystem(listOf(Vec2(1.0, 2.0), Vec2(5.0, 6.0)), emptyList(), emptySet(), emptyList(), heights = mapOf(1 to 3.0))
        val solved = assertIs<SketchSolution.Solved>(solver.solve(system))
        assertEquals(5, solved.freedom)
        assertEquals(mapOf(1 to 3.0), solved.heights, "drawn where it was, at its height")
    }

    @Test
    fun aFlatPointCoincidentWithAFreeOneBringsItDownToThePlane() {
        val system = SketchSystem(
            listOf(Vec2(10.0, 0.0), Vec2(12.0, 1.0)),
            emptyList(),
            setOf(0),
            listOf(SketchRelation.Coincident(0, 1)),
            heights = mapOf(1 to 8.0),
        )
        val solved = assertIs<SketchSolution.Solved>(solver.solve(system))
        assertTrue(near(at(solved, 1), Vec3(10.0, 0.0, 0.0)), "on the flat point: ${at(solved, 1)}")
        assertEquals(0, solved.freedom)
    }

    @Test
    fun freeLinesHeldParallelSquareAndAtAnAngleInSpace() {
        // A fixed line up the height, and three free lines from free points.
        val points = listOf(Vec2(0.0, 0.0), Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(6.0, 1.0), Vec2(-5.0, 0.0), Vec2(-4.0, 3.0))
        val heights = mapOf(1 to 10.0, 2 to 0.0, 3 to 9.0, 4 to 2.0, 5 to 4.0)
        val fixed = setOf(0, 1)
        fun solve(relation: SketchRelation) =
            assertIs<SketchSolution.Solved>(solver.solve(SketchSystem(points, emptyList(), fixed, listOf(relation), heights)))
        val up = Vec3(0.0, 0.0, 1.0)
        val parallel = solve(SketchRelation.Parallel(0, 1, 2, 3))
        val way = at(parallel, 3) - at(parallel, 2)
        assertTrue((way cross up).length / way.length < 1e-6, "upright as the fixed line: $way")
        val square = solve(SketchRelation.Perpendicular(0, 1, 4, 5))
        val across = at(square, 5) - at(square, 4)
        assertTrue(abs(across dot up) / across.length < 1e-6, "level, square to the upright: $across")
        val angled = solve(SketchRelation.Angle(0, 1, 2, 3, PI / 3))
        val slant = at(angled, 3) - at(angled, 2)
        assertTrue(abs(acos((slant dot up) / slant.length) - PI / 3) < 1e-6, "60 degrees off the upright: $slant")
    }

    @Test
    fun aFreeLineHeldAlongAWayAndAFreePointPinnedInSpace() {
        val system = SketchSystem(
            listOf(Vec2(1.0, 1.0), Vec2(4.0, 2.0)),
            emptyList(),
            emptySet(),
            listOf(SketchRelation.PinnedAt(0, Vec3(1.0, 1.0, 5.0)), SketchRelation.AlongWay(0, 1, Vec3(1.0, 0.0, 0.0))),
            heights = mapOf(0 to 4.0, 1 to 6.0),
        )
        val solved = assertIs<SketchSolution.Solved>(solver.solve(system))
        assertTrue(near(at(solved, 0), Vec3(1.0, 1.0, 5.0)), "pinned in space: ${at(solved, 0)}")
        val runs = at(solved, 1) - at(solved, 0)
        assertTrue(abs(runs.y) < 1e-6 && abs(runs.z) < 1e-6 && runs.x > 0.0, "along x: $runs")
        assertEquals(1, solved.freedom, "only its length is left")
    }

    @Test
    fun aFlatSketchSolvesWithTheSameWorkWhetherOrNotItCouldHaveFreePoints() {
        val drawn = listOf(Vec2(0.0, 0.0), Vec2(9.0, 1.0), Vec2(10.0, 8.0))
        val relations = listOf(SketchRelation.Horizontal(0, 1), SketchRelation.Distance(1, 2, 7.0), SketchRelation.Vertical(1, 2))
        // Each solver's own tolerance, a hair apart, so neither finds the other's pieces kept and both solve them.
        val flat = SketchSolver(tolerance = 1.000000001e-9).also { it.solve(SketchSystem(drawn, emptyList(), setOf(0), relations)) }.work
        // The same sketch beside a free point no relation reads: the flat piece costs what it cost alone.
        val beside = SketchSolver(tolerance = 1.000000002e-9).also {
            it.solve(SketchSystem(drawn + Vec2(50.0, 50.0), emptyList(), setOf(0), relations, heights = mapOf(3 to 20.0)))
        }.work
        assertEquals(flat.unknownsStepped, beside.unknownsStepped)
        assertEquals(flat.largestStep, beside.largestStep)
    }
}
