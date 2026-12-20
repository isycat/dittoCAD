package dittocad.kernel

import dittocad.kernel.blend.TorusRim
import dittocad.kernel.blend.along
import dittocad.kernel.blend.closedLoop
import dittocad.kernel.blend.sectionNear
import dittocad.kernel.blend.segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesMeeting
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TorusRimTest {
    private val radius = 0.5
    private val outer = 5.0
    private val inner = outer - radius
    private val width = 0.07
    private val tolerance = Tolerance.DEFAULT
    private val p = Vec3(sqrt(outer * outer - width * width), -width, 0.0)
    private val e = mirror(p)
    private val n = Vec3(-0.5, sqrt(3.0) / 2.0, 0.0)
    private val u = Vec3(-n.y, n.x, 0.0)
    private val foot = p + u * distance(p)

    private fun mirror(p: Vec3) = Vec3(p.x, -p.y, p.z)

    private fun distance(start: Vec3): Double {
        val x = -(start dot u)
        return x - sqrt(x * x + inner * inner - (start dot start))
    }

    private fun circlePart(a: Vec3, b: Vec3): Double {
        val turn = atan2((a cross b).z, a dot b)
        return (a dot a) * (turn - sin(turn))
    }

    private fun area(): Double {
        val q = p + u * distance(p + n * radius)
        val centre = q + n * radius
        val to = centre - e
        val v = mirror(u)
        val t = (to dot v) - sqrt(radius * radius - (to dot mirror(n)) * (to dot mirror(n)))
        val s = e + v * t
        val polygon = (((e - p) cross (s - p)) + ((s - p) cross (q - p))).z
        return (polygon + circlePart(p, e) + circlePart(s - centre, q - centre)) / 2.0
    }

    private fun face(shape: Surface, name: String, vararg edges: Edge): Face =
        Face(shape, true, listOf(closedLoop(edges.toList(), shape, true)), FaceName(name))

    private fun frame(p: Vec3) = Frame.fromZ(p, Vec3.Z, Vec3.Y)

    private val left = Plane(Frame.fromZ(p, -n))
    private val right = Plane(Frame.fromZ(e, -mirror(n)))

    private inner class Cap(val centre: Vec3, val up: Vec3, val key: String) {
        private val torus = Torus(frame(centre), inner, radius)
        val a = Vertex(centre + p)
        val b = Vertex(centre + e)
        val c = Vertex(centre + foot + up * radius)
        val d = Vertex(centre + mirror(foot) + up * radius)
        val outerEdge = along(Circle(frame(centre), outer), a, b, centre + Vec3.X * outer)
        private val offset = centre + up * radius
        private val innerEdge = along(Circle(frame(offset), inner), c, d, offset + Vec3.X * inner)
        val back = segment(c, d)

        private fun section(shape: Plane, a: Vertex, b: Vertex): Edge {
            val mid = (a.position + b.position) / 2.0
            val cuts = sectionNear(shape, torus, mid, radius, tolerance, listOf(a.position, b.position), true)
            return along(cuts, a, b, mid)
        }

        val first = section(left, a, c)
        val second = section(right, b, d)
        val round = face(torus, key + "Round", outerEdge, innerEdge, first, second)
        val stop = face(Plane(Frame.fromZ(offset, up)), key + "Stop", innerEdge, back)
    }

    private class Tooth(val body: Body, val edge: Edge)

    private fun tooth(length: Double): Tooth {
        val low = Cap(Vec3.ZERO, -Vec3.Z, "low")
        val high = Cap(Vec3.Z * length, Vec3.Z, "high")
        val a = segment(low.a, high.a)
        val b = segment(low.b, high.b)
        val c = segment(low.c, high.c)
        val d = segment(low.d, high.d)
        val rim = face(Cylinder(frame(Vec3.ZERO), outer), "rim", a, b, low.outerEdge, high.outerEdge)
        val one = face(left, "left", a, c, low.first, high.first)
        val two = face(right, "right", b, d, low.second, high.second)
        val base = face(Plane(Frame.fromZ(foot, -Vec3.X)), "back", c, d, low.back, high.back)
        return Tooth(Body(listOf(rim, one, two, base, low.round, low.stop, high.round, high.stop)), a)
    }

    private fun volume(length: Double): Double {
        val (tooth, edge) = tooth(length).let { it.body to it.edge }
        val original = checkedProperties(tooth).volume
        val made = assertNotNull(TorusRim(tooth, edge, radius, tolerance).made("fillet"))
        val fillet = made.faces.single { it.surface is Cylinder }
        assertNear(radius, (fillet.surface as Cylinder).radius)
        val rails = fillet.edges.filter { it.curve is Line }
        val turns = rails.map { line ->
            val flank = made.facesOn(line).single { it !== fillet }
            flank.normalAt(line.midpoint) dot fillet.normalAt(line.midpoint)
        }
        assertNear(1.0, turns.max())
        assertTrue(turns.min() < 1.0 - tolerance.angular)
        for (arc in fillet.edges - rails.toSet()) {
            val cap = made.facesOn(arc).single { it !== fillet }
            assertTrue(cap.surface is Torus)
            assertNear(0.0, cap.surface.signedDistance(arc.midpoint))
        }
        val removed = original - checkedProperties(made).volume
        assertTrue(removed > length * area() && removed < (length + 2.0 * radius) * area())
        return removed
    }

    @Test
    fun theCylinderStopsAgainstTheFarFlankBeforeItsTangentPoint() {
        val short = volume(2.0)
        val long = volume(4.0)
        assertNear(2.0 * area(), long - short)
    }

    @Test
    fun distantVolumesAddNoChecks() {
        val part = tooth(2.0)
        fun checks(count: Int): Int {
            val others = (1..count).flatMap {
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))).orThrow().faces
            }
            val model = Body(part.body.faces + others)
            var seen = 0
            val change = TorusRim(model, part.edge, radius, tolerance) { box, margin ->
                model.facesMeeting(box, margin).also { seen += it.size }
            }
            val made = assertNotNull(change.made("round"))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }
}
