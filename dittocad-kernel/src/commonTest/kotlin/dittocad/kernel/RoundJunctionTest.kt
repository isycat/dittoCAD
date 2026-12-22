package dittocad.kernel

import dittocad.kernel.construct.TangentBorder
import dittocad.kernel.construct.continuedAlong
import dittocad.kernel.construct.retainedCrossing
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RoundJunctionTest {
    private val fit = Tolerance.DEFAULT
    private val linear = listOf(0.0, 0.0, 1.0, 1.0)
    private val quadratic = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

    @Test
    fun aTrimmedSeamContinuesOnTheTangentBorderInBothDirections() {
        val foot = Vec3.Y * 0.3
        val toe = Vec3.X * 0.3
        val old = Circle(Frame.WORLD.copy(origin = foot + toe), 0.3)
        val rolling = TangentBorder(Plane(Frame.fromZ(Vec3.ZERO, Vec3.Y)), Plane(Frame.fromZ(Vec3.ZERO, Vec3.X)), old, fit)
        val rail = BSplineCurve(1, linear, listOf(Vec3.ZERO, foot))
        val seam = Edge(rail, 0.0, 1.0, Vertex(Vec3.ZERO), Vertex(foot))
        val net = listOf(Vec3.ZERO, Vec3.Y).map { listOf(it, it + Vec3.Z, it + Vec3.Z * 2.0 + Vec3.X) }
        val patch = BSplineSurface(1, 2, linear, quadratic, net)
        for (surface in listOf(patch, patch.transposed())) {
            val side = assertNotNull(rolling.on(surface, seam))
            val contact = assertNotNull(rolling.at(side, foot, toe, 0.5))
            assertNear(Vec3.Y * 0.5, contact.onRim)
            assertNear(Vec3.X * 0.5, contact.onPlane)
            assertNear(Vec3(0.5, 0.5, 0.0), contact.circle.frame.origin)
            assertNull(rolling.at(side, foot, toe, 2.0))
        }
        val tilted = patch.copy(net = net.map { listOf(it.first(), it[1] + Vec3.X, it.last()) })
        assertNull(rolling.on(tilted, seam))
        val bent = BSplineCurve(2, quadratic, listOf(Vec3.ZERO, Vec3.Y * 2.0, foot))
        assertNull(rolling.at(bent, foot, toe, 0.5))
    }

    @Test
    fun aShortRationalRimTakesOnlyTheContinuationThatMatchesItsNeighbour() {
        val arc = BSplineCurve(2, quadratic, listOf(Vec3.X, Vec3.X + Vec3.Y, Vec3.Y), listOf(1.0, sqrt(0.5), 1.0))
        fun strip(curve: BSplineCurve, offset: Vec3): BSplineSurface {
            val rows = listOf(curve.points, curve.points.map { it + offset })
            return BSplineSurface(1, 2, linear, curve.knots, rows, curve.weights?.let { listOf(it, it) })
        }
        val full = strip(arc, Vec3.Z)
        val neighbour = strip(arc, -Vec3.Z)
        for (span in listOf(0.0 to 0.8, 0.2 to 1.0)) {
            val short = strip(arc.between(span.first, span.second), Vec3.Z)
            val t = if (span.first == 0.0) 0.9 else 0.1
            val point = arc.point(t)
            val extended = assertNotNull(short.continuedAlong(neighbour, point, fit))
            for (u in listOf(0.0, 0.5, 1.0)) {
                for (v in listOf(span.first, 0.5, span.second, t)) {
                    val uv = Vec2(u, v)
                    assertNear(full.point(uv), extended.point(uv))
                }
            }
            assertNull(short.continuedAlong(neighbour, arc.point(0.5), fit))
            assertNull(short.continuedAlong(neighbour.copy(weights = null), point, fit))
        }
    }

    @Test
    fun twoCrossingsCloserThanTheImportedDepthFitKeepTheOneFacingTheUncutEnd() {
        val rim = Circle(Frame.WORLD, 10.0)
        val edge = Edge(rim, -0.02, 0.81, Vertex(rim.point(-0.02)), Vertex(rim.point(0.81)))
        val radius = 0.5
        val d = rim.radius + radius - 0.00003424
        val plane = Plane(Frame.fromZ(Vec3.ZERO, Vec3.X))
        val pipe = Pipe(Line(Vec3.X * d, Vec3.Z), radius, plane, -PI)
        val angle = acos((rim.radius * rim.radius + d * d - radius * radius) / (2.0 * rim.radius * d))
        val a = rim.point(-angle)
        val b = rim.point(angle)
        assertNear(b, assertNotNull(retainedCrossing(edge, edge.startVertex, pipe, a)))
        assertNear(a, assertNotNull(retainedCrossing(edge, edge.endVertex, pipe, b)))
        assertNull(retainedCrossing(edge, edge.startVertex, pipe, b))
        val touching = Pipe(Line(Vec3.X * (rim.radius + radius), Vec3.Z), radius, plane, -PI)
        assertNull(retainedCrossing(edge, edge.startVertex, touching, rim.point(0.0)))
    }
}
