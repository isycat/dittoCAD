package dittocad.kernel

import dittocad.kernel.boolean.FaceCells
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cell
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.SectionWork
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.bendAlong
import dittocad.kernel.geometry.hessian
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counted work checks for [SectionAcross], [FaceCells] edge-bound halving, and [OffsetSurface] directional bending:
 * - [SectionAcross] caches its sampled tangents and axis extremes so repeated queries and edge halvings do no redundant solves.
 * - [OffsetSurface] directional bending past a border evaluates two directional steps instead of a full six-point Hessian.
 */
class SectionAcrossWorkTest {
    private fun curvedPatch(): BSplineSurface {
        val knots = List(DEGREE + 1) { 0.0 } + List(DEGREE + 1) { 1.0 }
        val net = (0..DEGREE).map { i ->
            val u = i.toDouble() / DEGREE
            (0..DEGREE).map { j ->
                val v = j.toDouble() / DEGREE
                val z = BUMP * sin(u * PI) * (1.0 - (v - 0.5) * (v - 0.5))
                Vec3(u * WIDTH, v * WIDTH, z)
            }
        }
        return BSplineSurface(DEGREE, DEGREE, knots, knots, net)
    }

    @Test
    fun offsetBendAlongPastBorderMatchesHessianWithFewerSteps() {
        val offset = OffsetSurface(curvedPatch(), OFFSET)
        val p = Vec3(-PAST, WIDTH * 0.35, OFFSET + 0.1)
        val along = Vec3(0.3, 0.9, -0.2).normalized()
        offset.parameters(p)

        val stepsBeforeHessian = offset.steps
        val expected = offset.hessian(p).form(along)
        val hessianSteps = offset.steps - stepsBeforeHessian

        val stepsBeforeBend = offset.steps
        val actual = offset.bendAlong(p, along)
        val bendSteps = offset.steps - stepsBeforeBend

        assertTrue(abs(actual - expected) <= MATCH * maxOf(1.0, abs(expected)), "bendAlong ($actual) matches hessian.form ($expected)")
        assertTrue(hessianSteps > 0L, "past-border hessian stepped on the offset")
        assertTrue(
            bendSteps < hessianSteps,
            "directional bendAlong ($bendSteps steps) takes fewer steps than hessian ($hessianSteps steps)",
        )
    }

    @Test
    fun sectionAcrossExtremesAndFaceCellsHalvingDoNotRepeatCurveSolves() {
        val offset = OffsetSurface(curvedPatch(), OFFSET)
        val wall = Plane(Frame(Vec3(0.0, WIDTH * 0.5, 0.0), Vec3.X, Vec3.Z))
        val region = Aabb(Vec3(-1.0, 0.0, -2.0), Vec3(WIDTH + 1.0, WIDTH, 4.0))
        val spine = (intersect(wall, offset, Tolerance.DEFAULT, region) as SurfaceIntersection.Curves).curves.first()
        val pipe = Pipe(spine, PIPE_RADIUS, wall, 0.0)
        val midU = spine.parameter(spine.point(WIDTH * 0.5))
        val tilted = Plane(Frame.fromZ(spine.point(midU), Vec3(1.0, 0.25, 0.15).normalized()))
        val section = SectionAcross(pipe, tilted, midU, 0.0, PI * 0.5)

        val pMid = section.point(0.5)
        assertTrue(abs(tilted.signedDistance(pMid)) <= Tolerance.DEFAULT.linear, "secant root lies on the cutter plane")
        assertTrue(abs(pipe.signedDistance(pMid)) <= Tolerance.DEFAULT.linear, "secant root lies on the pipe")

        val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)
        axes.forEach { section.extremes(it) }
        val crossingsAfterFirst = SectionWork.crossings
        repeat(1000) { axes.forEach { section.extremes(it) } }
        assertEquals(crossingsAfterFirst, SectionWork.crossings, "cached coordinate axis extremes solve no extra crossings")

        val countCells = { queries: Int ->
            val fresh = SectionAcross(pipe, tilted, midU, 0.0, PI * 0.5)
            val edge = Edge(fresh, 0.0, 1.0, Vertex(fresh.point(0.0)), Vertex(fresh.point(1.0)))
            val face = Face(tilted, true, listOf(Loop(listOf(Coedge(edge, true)))), FaceName("cap"))
            val other = Face(wall, true, emptyList(), FaceName("wall"))
            val cells = FaceCells(Tolerance.DEFAULT) { 0.0 }
            val holdsNone = cells.holdsNone(face, other)
            val before = SectionWork.crossings
            val base = pMid + Vec3(0.0, 0.0, 0.05)
            for (k in 0 until queries) {
                val at = base + Vec3(0.0, 0.0, (k % 10) * 1e-4)
                holdsNone(Cell(at, 0.02, tilted, 0.0, tilted.frame.z, 0.0))
            }
            SectionWork.crossings - before
        }
        val workSmall = countCells(10)
        val workLarge = countCells(1000)
        assertEquals(workSmall, workLarge, "repeated FaceCells halvings do not grow SectionAcross solves (10 vs 1,000 queries)")
    }

    private companion object {
        const val DEGREE = 3
        const val WIDTH = 6.0
        const val BUMP = 0.8
        const val OFFSET = 0.5
        const val PAST = 0.4
        const val PIPE_RADIUS = 0.4
        const val MATCH = 1e-5
    }
}
