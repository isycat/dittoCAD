package dittocad.constraints

import dittocad.kernel.math.Vec2
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Sketches solved from where they were drawn, with what they leave free, what they repeat and what they cannot hold. */
class SketchSolverTest {
    private val solver = SketchSolver()

    // The origin, which stays put, and a rectangle drawn roughly around 40 by 20.
    private val drawn = listOf(Vec2(0.0, 0.0), Vec2(0.5, 0.3), Vec2(39.0, 1.0), Vec2(41.0, 19.0), Vec2(-1.0, 21.0))
    private val shape = listOf(
        SketchRelation.Coincident(0, 1),
        SketchRelation.Horizontal(1, 2),
        SketchRelation.Horizontal(3, 4),
        SketchRelation.Vertical(2, 3),
        SketchRelation.Vertical(4, 1),
    )
    private val width = SketchRelation.HorizontalDistance(1, 2, 40.0)
    private val height = SketchRelation.VerticalDistance(2, 3, 20.0)

    private fun rectangle(vararg more: SketchRelation) = SketchSystem(drawn, emptyList(), setOf(0), shape + width + height + more)

    @Test
    fun aRectangleWithItsCornerAtTheOriginAndBothSizesIsFullyDefined() {
        val solved = assertIs<SketchSolution.Solved>(solver.solve(rectangle()))
        val expected = listOf(Vec2(0.0, 0.0), Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 20.0), Vec2(0.0, 20.0))
        expected.zip(solved.points).forEach { (want, got) -> assertNear(want, got) }
        assertEquals(0, solved.freedom)
        assertEquals(emptySet(), solved.freePoints)
        assertEquals(emptyList(), solved.redundant)
    }

    @Test
    fun withoutItsWidthTheRightSideCanStillMoveAcross() {
        val solved = assertIs<SketchSolution.Solved>(solver.solve(SketchSystem(drawn, emptyList(), setOf(0), shape + height)))
        assertEquals(1, solved.freedom)
        assertEquals(setOf(2, 3), solved.freePoints)
        assertNear(Vec2(40.0, 0.0), solved.points[2], "the free side settles midway between where its corners were drawn")
    }

    @Test
    fun aFreePointSaysWhichWayItCanGo() {
        // Without its width, the right side's corners slide across only.
        val across = assertIs<SketchSolution.Solved>(solver.solve(SketchSystem(drawn, emptyList(), setOf(0), shape + height)))
        assertEquals(setOf(2, 3), across.motions.keys)
        across.motions.values.forEach { ways ->
            assertEquals(1, ways.size)
            assertNear(Vec2(1.0, 0.0), Vec2(abs(ways.single().x), abs(ways.single().y)), "across")
        }
        // A point on a slanted line slides along it; a point held by nothing goes anywhere.
        val slanted = SketchSystem(
            listOf(Vec2(0.0, 0.0), Vec2(10.0, 10.0), Vec2(4.0, 4.5), Vec2(30.0, 5.0)),
            emptyList(),
            setOf(0, 1),
            listOf(SketchRelation.OnLine(2, 0, 1)),
        )
        val solved = assertIs<SketchSolution.Solved>(solver.solve(slanted))
        val along = solved.motions.getValue(2).single()
        assertTrue(abs(abs(along.x) - abs(along.y)) < 1e-6, "along the 45° line: $along")
        assertEquals(2, solved.motions.getValue(3).size)
    }

    @Test
    fun aSizeTheOthersAlreadyGiveIsRedundantAndOneThatContradictsThemConflicts() {
        val repeated = assertIs<SketchSolution.Solved>(solver.solve(rectangle(SketchRelation.HorizontalDistance(4, 3, 40.0))))
        assertEquals(listOf(shape.size + 2), repeated.redundant, "the second width holds, and adds nothing")
        val conflict = assertIs<SketchSolution.Conflict>(solver.solve(rectangle(SketchRelation.HorizontalDistance(4, 3, 30.0))))
        assertTrue(shape.size in conflict.conflicting && shape.size + 2 in conflict.conflicting, "both widths: ${conflict.conflicting}")
        assertTrue(conflict.residual > 1.0)
    }

    @Test
    fun aCircleTangentToALineSitsOnTheSideItWasDrawnOn() {
        val points = listOf(Vec2(0.0, 0.0), Vec2(50.0, 0.0), Vec2(20.0, 12.0))
        val system = SketchSystem(
            points,
            listOf(5.0),
            setOf(0, 1),
            listOf(
                SketchRelation.Tangent(0, 1, 2, 0, left = true),
                SketchRelation.Radius(0, 10.0),
                SketchRelation.HorizontalDistance(0, 2, 20.0),
            ),
        )
        val solved = assertIs<SketchSolution.Solved>(solver.solve(system))
        assertNear(Vec2(20.0, 10.0), solved.points[2])
        assertEquals(0, solved.freedom)
    }

    @Test
    fun anArcsEndsStayOnItsCircleAndPerpendicularLinesMeetSquare() {
        val points = listOf(Vec2(0.0, 0.0), Vec2(10.0, 1.0), Vec2(-1.0, 9.0), Vec2(9.0, 9.0))
        val system = SketchSystem(
            points,
            listOf(9.0),
            setOf(0),
            listOf(
                SketchRelation.OnCircle(1, 0, 0),
                SketchRelation.OnCircle(2, 0, 0),
                SketchRelation.Perpendicular(0, 1, 0, 2),
                SketchRelation.Radius(0, 10.0),
                SketchRelation.Parallel(0, 1, 2, 3),
            ),
        )
        val solved = assertIs<SketchSolution.Solved>(solver.solve(system))
        val (centre, start, end) = solved.points
        assertNear(10.0, start.distanceTo(centre))
        assertNear(10.0, end.distanceTo(centre))
        assertNear(0.0, (start - centre) dot (end - centre))
        assertNear(0.0, (start - centre) cross (solved.points[3] - end))
    }

    private fun assertNear(expected: Vec2, actual: Vec2, what: String = "") {
        assertTrue(expected.distanceTo(actual) < 1e-7, "$what: expected $expected, got $actual")
    }

    private fun assertNear(expected: Double, actual: Double) {
        assertTrue(abs(expected - actual) < 1e-7, "expected $expected, got $actual")
    }

    /** Three distances that need a triangle, drawn nearly in a line, take more steps than one for each unknown. */
    @Test
    fun aSketchThatDoesNotSettleWithinItsStepsSaysSoRatherThanNamingAConflict() {
        val system = SketchSystem(
            listOf(Vec2(0.0, 0.0), Vec2(1.0, 0.0), Vec2(2.0, 0.1)),
            emptyList(),
            setOf(0),
            listOf(SketchRelation.Distance(0, 1, 50.0), SketchRelation.Distance(1, 2, 50.0), SketchRelation.Distance(0, 2, 70.0)),
        )
        val unsettled = assertIs<SketchSolution.Unsettled>(SketchSolver(stepsPerUnknown = 1).solve(system))
        assertEquals(5, unsettled.steps, "one for each of the four unknowns, and one more")
        assertEquals(listOf(0, 1, 2), unsettled.unsettled, "the three distances of the piece that did not settle")
        assertEquals(system.points, unsettled.points, "its points stay where they were drawn")
        assertIs<SketchSolution.Solved>(solver.solve(system))
    }

    /** 50 squares apart, 200 lines each held level or upright and the first sized: 400 entities to drag about in. */
    private fun squares(nudged: Int? = null): SketchSystem {
        val points = (0 until 50).flatMap { i ->
            val (x, y) = (i % 10) * 30.0 to (i / 10) * 30.0
            listOf(Vec2(x, y), Vec2(x + 10.0, y), Vec2(x + 10.0, y + 10.0), Vec2(x, y + 10.0))
        }.mapIndexed { index, at -> if (index == nudged) at + Vec2(3.0, 2.0) else at }
        val relations = (0 until 50).flatMap { i ->
            val b = 4 * i
            listOf(
                SketchRelation.Horizontal(b, b + 1),
                SketchRelation.Vertical(b + 1, b + 2),
                SketchRelation.Horizontal(b + 2, b + 3),
                SketchRelation.Vertical(b + 3, b),
                SketchRelation.Distance(b, b + 1, 10.0),
            )
        }
        return SketchSystem(points, emptyList(), emptySet(), relations)
    }

    /**
     * A sketch of many shapes is solved a piece at a time: one point of one square dragged steps that square's eight
     * unknowns alone, and the 49 as they were are taken as the last solve left them (performance; counted, never
     * timed).
     */
    @Test
    fun aDragInOneOfManyShapesStepsThatShapeAlone() {
        val settled = SketchSolver()
        val still = assertIs<SketchSolution.Solved>(settled.solve(squares()))
        assertEquals(0, settled.work.steps, "a sketch where its relations hold takes no step")
        assertEquals(50 * 3, still.freedom, "each square free to move, and to grow upright")
        val dragged = SketchSolver()
        val solved = assertIs<SketchSolution.Solved>(dragged.solve(squares(nudged = 5)))
        assertTrue(dragged.work.steps > 0, "the dragged square steps")
        assertEquals(1, dragged.work.piecesSolved, "the 49 squares as they were are taken as they were solved")
        assertEquals(8, dragged.work.largestStep, "no step solves for more than one square's unknowns")
        assertTrue(dragged.work.unknownsStepped <= 8L * dragged.work.steps, "${dragged.work.unknownsStepped}")
        assertNear(solved.points[4].y, solved.points[5].y)
        assertNear(10.0, solved.points[4].distanceTo(solved.points[5]))
    }
}
