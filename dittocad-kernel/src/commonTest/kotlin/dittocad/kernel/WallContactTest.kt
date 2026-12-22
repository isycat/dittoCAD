package dittocad.kernel

import dittocad.kernel.construct.WallContact
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WallContactTest {
    private val fit = Tolerance.DEFAULT
    private val seam = Line(Vec3.ZERO, Vec3.X)
    private val patch = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.Y), 2.0)

    private fun trace(z: List<Double>, root: Vec3, surface: Cylinder = patch): Edge {
        val degree = z.lastIndex
        val knots = List(z.size) { 0.0 } + List(z.size) { 1.0 }
        val span = if (surface === patch) 1.0 else 3.0
        val net = z.mapIndexed { i, height ->
            listOf(-4.0, 4.0).map { x -> Vec3(x, span * (2.0 * i / degree - 1.0), height) }
        }
        val wall = BSplineSurface(degree, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), net)
        val region = Aabb(Vec3(-3.0, -span, -1.5), Vec3(3.0, span, 1.5))
        val curves = (intersect(surface, wall, fit, region) as SurfaceIntersection.Curves).curves
        val path = curves.filterIsInstance<IntersectionCurve>().single { it.point(it.parameter(root)).distanceTo(root) <= fit.linear }
        val middle = path.parameter(root) + (path.period ?: 0.0)
        val low = path.period?.let { middle - it / 4 } ?: path.knots.first()
        val high = path.period?.let { middle + it / 4 } ?: path.knots.last()
        return Edge(path, low, high, Vertex(path.point(low)), Vertex(path.point(high)))
    }

    private fun contact(a: Edge, b: Edge, at: Vec3, surface: Cylinder = patch): WallContact? {
        val x = a.parameterOf(at)
        val p = a.curve.point(x)
        val y = b.parameterOf(p)
        assertTrue(p.distanceTo(b.curve.point(y)) <= fit.linear)
        return WallContact(p, x, y).onSeam(a, b, seam, surface, fit)
    }

    @Test
    fun aTangentContactUsesTheCommonGeneratorInEitherOrder() {
        for (root in listOf(Vec3.X * 2.0, Vec3.X * -2.0)) {
            val a = trace(listOf(1.0, -1.0, 1.0), root)
            val b = trace(listOf(-1.0, 1.0, -1.0), root)
            for (shift in listOf(-3, 3)) {
                val p = root + Vec3.Y * (shift * fit.linear)
                atRoot(a, b, p, root)
                atRoot(b, a, p, root)
            }
        }
    }

    private fun atRoot(left: Edge, right: Edge, p: Vec3, root: Vec3) {
        val hit = assertNotNull(contact(left, right, p))
        assertTrue(hit.point.distanceTo(root) <= fit.linear)
        assertTrue(left.curve.point(hit.first).distanceTo(root) <= fit.linear)
        assertTrue(right.curve.point(hit.second).distanceTo(root) <= fit.linear)
    }

    @Test
    fun wrappedTracesKeepTheContactOnTheirOwnTurn() {
        val surface = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.Z), 2.0)
        val root = Vec3.X * 2.0
        val a = trace(listOf(1.0, -1.0, 1.0), root, surface)
        val b = trace(listOf(-1.0, 1.0, -1.0), root, surface)
        val hit = assertNotNull(contact(a, b, root + Vec3.Y * (3 * fit.linear), surface))
        assertTrue(hit.first in a.start..a.end && hit.first > assertNotNull(a.curve.period))
        assertTrue(hit.second in b.start..b.end && hit.second > assertNotNull(b.curve.period))
        assertTrue(hit.point.distanceTo(root) <= fit.linear)
    }

    @Test
    fun tracesMeetingAgainAfterSeparatingKeepBothRoots() {
        val root = Vec3.X * 2.0
        val a = trace(listOf(9.0, -7.0, 5.0, -3.0).map { it / 8 }, root)
        val b = trace(listOf(-9.0, 7.0, -5.0, 3.0).map { it / 8 }, root)
        assertNull(contact(a, b, root + Vec3.Y * 0.5))
    }
}
