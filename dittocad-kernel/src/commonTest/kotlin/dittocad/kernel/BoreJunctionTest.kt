package dittocad.kernel

import dittocad.kernel.construct.BoreJunction
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BoreJunctionTest {
    private val radius = 4.0
    private val wall = 0.5
    private val slope = 10.0
    private val depth = 0.125
    private val sweep = PI / 2
    private val fit = Tolerance.DEFAULT
    private val circle = Circle(Frame.WORLD, radius)
    private val a = Vertex(circle.point(0.0))
    private val b = Vertex(circle.point(sweep))
    private val rim = Edge(circle, 0.0, sweep, a, b)

    private fun bore(depth: Double): Face {
        val half = sweep / 2
        val tip = Vertex(circle.point(half) - Vec3.Z * depth)
        fun rail(u: Double, v: Double, start: Vertex, end: Vertex): Coedge {
            val curve = circle.asSpline(u, v, fit.linear)
            val points = curve.points.mapIndexed { i, p ->
                val height = if (i == 0) start.position.z else end.position.z
                p + Vec3.Z * height
            }
            return Coedge(Edge(curve.copy(points = points), curve.from, curve.to, start, end), true)
        }
        val loop = Loop(listOf(Coedge(rim, false), rail(0.0, half, a, tip), rail(half, sweep, tip, b)))
        return Face(Cylinder(Frame.WORLD, radius), false, listOf(loop.reversed()), FaceName("bore"))
    }

    private fun shoulder(): Face {
        val tip = Vertex(-Vec3.Z * (radius / slope))
        fun line(p: Vertex, q: Vertex): Coedge {
            val v = q.position - p.position
            return Coedge(Edge(Line(p.position, v.normalized()), 0.0, v.length, p, q), true)
        }
        val loop = Loop(listOf(Coedge(rim, true), line(b, tip), line(tip, a)))
        return Face(Cone(Frame.WORLD, radius, slope), true, listOf(loop.reversed()), FaceName("shoulder"))
    }

    @Test
    fun aShallowShoulderEndsOnTheWidenedBore() {
        val cone = shoulder()
        val face = bore(depth)
        val scale = hypot(1.0, slope)
        val start = radius - wall / scale
        val width = radius + wall - start
        val height = depth + wall * slope / scale
        val volume = width * (start * height + width * ((height + start / slope) / 2 + width / (3 * slope)))
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val group = Body(listOf(cone, face) + others)
            var seen = 0
            val junction = BoreJunction(wall, fit, emptySet())
            val tool = assertNotNull(junction.tool(group.facesCalled(face.name).single()) { group.facesOn(it).also { seen++ } })
            assertEquals(1, seen)
            assertNear(volume * sweep, checkedProperties(tool).volume)
            assertNear(wall * (scale + 1.0) / slope, tool.bounds.max.z)
        }
    }

    @Test
    fun anOpenShoulderAndALongBoreStayUntouched() {
        val cone = shoulder()
        val face = bore(depth)
        val long = bore(wall)
        assertNull(BoreJunction(wall, fit, setOf(cone.name)).tool(face, Body(listOf(cone, face))::facesOn))
        assertNull(BoreJunction(wall, fit, emptySet()).tool(long, Body(listOf(cone, long))::facesOn))
    }
}
