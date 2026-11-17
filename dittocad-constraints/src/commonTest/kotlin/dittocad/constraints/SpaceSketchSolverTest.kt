package dittocad.constraints

import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Sketches in space, against the model's faces, edges and axes: solved from where drawn, with freedom and conflicts. */
class SpaceSketchSolverTest {
    private val solver = SpaceSketchSolver()
    private val x = Vec3(1.0, 0.0, 0.0)
    private val y = Vec3(0.0, 1.0, 0.0)
    private val z = Vec3(0.0, 0.0, 1.0)

    private fun near(want: Vec3, got: Vec3, what: String = "") = assertTrue(want.distanceTo(got) < 1e-6, "$what: wanted $want, got $got")

    @Test
    fun aPieceThatDoesNotSettleLeavesTheOthersSolved() {
        // Three distances that need a triangle, drawn nearly in a line, and apart from them a point held on a plane.
        val system = SpaceSystem(
            listOf(Vec3.ZERO, Vec3(1.0, 0.0, 0.0), Vec3(2.0, 0.1, 0.0), Vec3(5.0, 5.0, 3.0)),
            setOf(0),
            listOf(
                SpaceRelation.Distance(0, 1, 50.0),
                SpaceRelation.Distance(1, 2, 50.0),
                SpaceRelation.Distance(0, 2, 70.0),
                SpaceRelation.OnPlane(3, Vec3.ZERO, z),
            ),
        )
        val unsettled = assertIs<SpaceSolution.Unsettled>(SpaceSketchSolver(stepsPerUnknown = 1).solve(system))
        assertEquals(listOf(0, 1, 2), unsettled.unsettled, "the three distances of the piece that did not settle")
        assertEquals(system.points.take(3), unsettled.points.take(3), "its points stay where they were drawn")
        near(Vec3(5.0, 5.0, 0.0), unsettled.points[3], "the point apart is on the plane")
        val solved = assertIs<SpaceSolution.Solved>(solver.solve(system))
        assertEquals(3 + 2, solved.freedom, "the triangle turns three ways about the fixed point; the point slides about the plane")
    }

    @Test
    fun aLineUpZFromAFixedPointIsHeldButForItsLength() {
        // The origin fixed, a line from it drawn roughly up.
        val system = SpaceSystem(listOf(Vec3.ZERO, Vec3(0.3, -0.2, 9.0)), setOf(0), listOf(SpaceRelation.Along(0, 1, z)))
        val solved = assertIs<SpaceSolution.Solved>(solver.solve(system))
        assertEquals(1, solved.freedom, "only its length")
        assertTrue(abs(solved.points[1].x) < 1e-9 && abs(solved.points[1].y) < 1e-9, "up z: ${solved.points[1]}")
        val sized = assertIs<SpaceSolution.Solved>(
            solver.solve(
                SpaceSystem(
                    system.points,
                    setOf(0),
                    system.relations + SpaceRelation.Distance(0, 1, 12.0),
                ),
            ),
        )
        assertEquals(0, sized.freedom)
        near(Vec3(0.0, 0.0, 12.0), sized.points[1])
    }

    @Test
    fun aPointOnAFaceAndOnARoundFaceAndOnAnEdge() {
        // On the top face of a 10 mm block, z = 10, facing up; on a 5 mm cylinder about z; on the edge along x at y = 0, z = 10.
        val onFace = SpaceRelation.OnPlane(0, Vec3(0.0, 0.0, 10.0), z)
        val onRound = SpaceRelation.OnCylinder(0, Vec3.ZERO, z, 5.0)
        val solved =
            assertIs<SpaceSolution.Solved>(solver.solve(SpaceSystem(listOf(Vec3(4.0, 1.0, 8.0)), emptySet(), listOf(onFace, onRound))))
        assertEquals(1, solved.freedom, "round the circle where the cylinder meets the face")
        val p = solved.points[0]
        assertTrue(abs(p.z - 10.0) < 1e-6 && abs(sqrt(p.x * p.x + p.y * p.y) - 5.0) < 1e-6, "on both: $p")
        val onEdge = SpaceRelation.OnLine(0, Vec3(0.0, 0.0, 10.0), x)
        val pinned =
            assertIs<SpaceSolution.Solved>(solver.solve(SpaceSystem(listOf(Vec3(4.0, 1.0, 8.0)), emptySet(), listOf(onEdge, onRound))))
        assertEquals(0, pinned.freedom)
        near(Vec3(5.0, 0.0, 10.0), pinned.points[0], "where the edge leaves the cylinder, nearest where drawn")
    }

    @Test
    fun aRightAngledPathOfTwoLinesAndItsRepeatsAndConflicts() {
        val drawn = listOf(Vec3.ZERO, Vec3(10.0, 0.5, 0.2), Vec3(10.5, 0.3, 7.0))
        val path = listOf(
            SpaceRelation.Along(0, 1, x),
            SpaceRelation.Perpendicular(0, 1, 1, 2),
            SpaceRelation.ParallelToPlane(1, 2, y),
            SpaceRelation.Distance(0, 1, 10.0),
            SpaceRelation.Distance(1, 2, 7.0),
            SpaceRelation.Angle(0, 1, 1, 2, PI / 2),
        )
        val solved = assertIs<SpaceSolution.Solved>(solver.solve(SpaceSystem(drawn, setOf(0), path)))
        assertEquals(0, solved.freedom)
        near(Vec3(10.0, 0.0, 0.0), solved.points[1])
        near(Vec3(10.0, 0.0, 7.0), solved.points[2])
        assertEquals(listOf(5), solved.redundant, "the right angle twice")
        val conflict =
            assertIs<SpaceSolution.Conflict>(solver.solve(SpaceSystem(drawn, setOf(0), path + SpaceRelation.Distance(0, 2, 5.0))))
        assertTrue(6 in conflict.conflicting, "the third side too short: ${conflict.conflicting}")
    }

    @Test
    fun parallelLinesAndAPointOnASphere() {
        val drawn = listOf(Vec3.ZERO, Vec3(3.0, 4.0, 1.0), Vec3(0.0, 0.0, 5.0), Vec3(2.0, 3.0, 6.5), Vec3(9.0, 1.0, 1.0))
        val relations = listOf(
            SpaceRelation.Pinned(0, Vec3.ZERO),
            SpaceRelation.Pinned(1, Vec3(3.0, 4.0, 0.0)),
            SpaceRelation.Pinned(2, Vec3(0.0, 0.0, 5.0)),
            SpaceRelation.Parallel(0, 1, 2, 3),
            SpaceRelation.OnSphere(4, Vec3.ZERO, 10.0),
        )
        val solved = assertIs<SpaceSolution.Solved>(solver.solve(SpaceSystem(drawn, emptySet(), relations)))
        val along = solved.points[3] - solved.points[2]
        assertTrue((along cross Vec3(3.0, 4.0, 0.0)).length < 1e-6, "parallel: $along")
        assertTrue(abs(solved.points[4].length - 10.0) < 1e-6)
        assertEquals(setOf(3, 4), solved.freePoints, "the second line's far end slides along it; the point roams the sphere")
        assertEquals(3, solved.freedom)
    }

    @Test
    fun pointsOnAConeAndATorus() {
        // A cone 5 across at its base on the XY plane, widening by a half for each unit up Z; a torus 20 round, its tube 3.
        val onCone = SpaceRelation.OnCone(0, Vec3.ZERO, z, 5.0, 0.5)
        val up = SpaceRelation.OnPlane(0, Vec3(0.0, 0.0, 4.0), z)
        val coned = assertIs<SpaceSolution.Solved>(solver.solve(SpaceSystem(listOf(Vec3(9.0, 1.0, 3.0)), emptySet(), listOf(onCone, up))))
        val p = coned.points[0]
        assertTrue(abs(sqrt(p.x * p.x + p.y * p.y) - 7.0) < 1e-6 && abs(p.z - 4.0) < 1e-6, "7 across at 4 up: $p")
        val onTorus = SpaceRelation.OnTorus(0, Vec3.ZERO, z, 20.0, 3.0)
        val level = SpaceRelation.OnPlane(0, Vec3.ZERO, z)
        val ringed =
            assertIs<SpaceSolution.Solved>(solver.solve(SpaceSystem(listOf(Vec3(24.0, 2.0, 1.0)), emptySet(), listOf(onTorus, level))))
        val q = ringed.points[0]
        assertTrue(abs(sqrt(q.x * q.x + q.y * q.y) - 23.0) < 1e-6 && abs(q.z) < 1e-6, "on the tube's outside, level: $q")
        assertEquals(1, ringed.freedom, "round the ring")
    }
}
