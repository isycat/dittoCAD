package dittocad.kernel

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A ruled surface one of whose curves lies in a plane meets the plane along that curve and along each ruling whose
 * other end lies in the plane too, found with no search of cells: a wall's side along an edge and the flat side of the
 * wall beside it, the faces meeting near smoothly, lie within the tolerance of each other a long way from the edge.
 */
class RuledOnAPlaneTest {
    private val tolerance = Tolerance.DEFAULT
    private val rail = Line(Vec3.ZERO, Vec3.X)

    // Rulings from (u, 0, 0) to (0, 1, u − 1): the one at u = 1 lies in z = 0, and the surface crosses the plane there.
    private val ruled = Ruled(rail, Line(Vec3(0.0, 1.0, -1.0), Vec3.Z), 0.0..2.0)
    private val plane = Plane(Frame.WORLD)
    private val region = Aabb(Vec3(-1.0, -1.0, -2.0), Vec3(3.0, 2.0, 2.0))

    @Test
    fun aRuledSurfaceMeetsAPlaneItsRailLiesInAlongTheRailAndTheRulingsInThePlane() {
        val before = TracingWork.cells
        val met = intersect(plane, ruled, tolerance, region)
        assertEquals(0L, TracingWork.cells - before, "no cells are searched")
        val curves = (met as SurfaceIntersection.Curves).curves
        assertEquals(2, curves.size, "the rail and one ruling: $curves")
        assertTrue(curves.any { it.coincidesWith(rail, tolerance) }, "the rail is one: $curves")
        val ruling = Line(Vec3.X, Vec3(-1.0, 1.0, 0.0).normalized())
        assertTrue(curves.any { it.coincidesWith(ruling, tolerance) }, "the ruling at u = 1 is one: $curves")
        assertEquals(1, met.crossings.size, "the ruling crosses the rail once")
        assertTrue(met.crossings.single().distanceTo(Vec3.X) <= tolerance.linear, "where the ruling leaves the rail")
        assertTrue(met.touching.isEmpty(), "the surface crosses the plane along the ruling: ${met.touching}")
    }
}
