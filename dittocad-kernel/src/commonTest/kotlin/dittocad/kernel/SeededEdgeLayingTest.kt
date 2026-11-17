package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.RegionTraces
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withEdgesOnTheirFaces
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val POINTS = 60
private const val SLOPE = 0.3

/** How far the file's edge lies off the plane: more than the loosest fit, so it is laid again. */
private const val OFF = 0.002

/**
 * A file's B-spline edge between a plane and a cone the plane cuts nearly along its axis, in a hyperbola, which is
 * traced, fitted loosely:
 * it is laid on the branch it stands for by following that branch from the edge's middle, without covering the region
 * round the edge in cells to find every branch there. Each such edge did that once or twice, the RC buggy file's spline
 * edges a sixth of its read.
 */
class SeededEdgeLayingTest {
    @Test
    fun aLooseEdgeIsLaidOnTheBranchThroughItsMiddle() {
        val cone = Cone(Frame.WORLD, 10.0, SLOPE)
        val plane = Plane(Frame(Vec3(10.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(-0.1, 0.0, 1.0) * (1 / sqrt(1.01))))
        val region = Aabb(Vec3(4.0, -6.0, -6.0), Vec3(16.0, 6.0, 6.0))
        val met = intersect(plane, cone, Tolerance.DEFAULT, region) as SurfaceIntersection.Curves
        val branch = met.curves.first()
        val (from, to) = branch.let { (it as IntersectionCurve).knots.last() * 0.1 to it.knots.last() * 0.4 }
        val points = (0 until POINTS).map { branch.point(from + (to - from) * it / (POINTS - 1)) + plane.frame.z * OFF }
        val knots = List(4) { 0.0 } + (1 until POINTS - 3).map { it.toDouble() } + List(4) { (POINTS - 3).toDouble() }
        val fitted = BSplineCurve(3, knots, points)
        val edge = Edge(fitted, fitted.from, fitted.to, Vertex(fitted.point(fitted.from)), Vertex(fitted.point(fitted.to)))
        val body = Body(
            listOf(
                Face(plane, true, listOf(Loop(listOf(Coedge(edge, true)))), FaceName("plane")),
                Face(cone, true, listOf(Loop(listOf(Coedge(edge, false)))), FaceName("cone")),
            ),
        )
        val before = RegionTraces.covered
        val laid = body.withEdgesOnTheirFaces(Tolerance.DEFAULT)
        assertEquals(0L, RegionTraces.covered - before, "regions covered in cells")
        val curve = laid.faces.first().edges.single().curve
        assertTrue(curve is IntersectionCurve, "the edge is laid on the branch: $curve")
    }
}
