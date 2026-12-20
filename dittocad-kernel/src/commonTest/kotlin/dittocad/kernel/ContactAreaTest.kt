package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Trace
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test

class ContactAreaTest {
    private val first = Cylinder(Frame.WORLD, 1.0)
    private val second = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Z), 1.0)

    // Intersecting unit cylinders give the two branches z = ±sin(u) with contact at u = 0.
    private fun patch(turn: Double, positive: Boolean): Face {
        val sign = if (positive) 1.0 else -1.0
        val angles = listOf(0.0, turn / 2, turn)
        val points = angles.map { Vec3(cos(it), sin(it), sign * sin(it)) }
        val rates = angles.map { Vec3(-sin(it), cos(it), sign * cos(it)).normalized() }
        val trace = Trace(points, rates, false, List(angles.lastIndex) { sqrt(2.0) })
        val curve = IntersectionCurve(first, second, trace)
        val start = Vertex(points.first())
        val top = Vertex(points.last())
        val base = Vertex(Vec3(cos(turn), sin(turn), 0.0))
        val arc = Edge(Circle(Frame.WORLD, 1.0), 0.0, turn, start, base)
        val side = Edge(Line(base.position, Vec3.Z * sign), 0.0, sin(turn), base, top)
        val seam = Edge(curve, curve.knots.first(), curve.knots.last(), start, top)
        val loop = Loop(listOf(Coedge(arc, true), Coedge(side, true), Coedge(seam, false)))
        return Face(first, positive, listOf(loop), FaceName("patch"))
    }

    @Test
    fun bothBranchesMeetAtTheSamePoint() {
        for (turn in listOf(0.01, 0.02)) {
            for (positive in listOf(false, true)) {
                val face = patch(turn, positive)
                assertNear(1.0 - cos(turn), -face.measure.area, Tolerance.DEFAULT.linear)
            }
        }
    }
}
