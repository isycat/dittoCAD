package dittocad.kernel

import dittocad.kernel.blend.TorusValley
import dittocad.kernel.blend.along
import dittocad.kernel.blend.closedLoop
import dittocad.kernel.blend.sectionNear
import dittocad.kernel.blend.segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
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
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TorusValleyTest {
    private val radius = 0.5
    private val major = 4.5
    private val minor = 0.5
    private val outer = major + minor
    private val tolerance = Tolerance.DEFAULT
    private val root = Vec3.X * major
    private val c = sqrt(3.0) / 2.0
    private val s = 0.5
    private val length = sqrt(outer * outer - major * major * s * s) - major * c
    private val half = s * length
    private val slope = PI / 3.0
    private val rear = Plane(Frame.fromZ(Vec3.X * (major * c), -Vec3.X))
    private val sides = listOf(-1.0, 1.0)
    private val ways = sides.map { Vec3(c, it * s, 0.0) }
    private val planes = sides.map { Plane(Frame.fromZ(root, Vec3(s, -it * c, 0.0))) }

    private fun face(shape: Surface, name: String, vararg edges: Edge): Face =
        Face(shape, true, listOf(closedLoop(edges.toList(), shape, true)), FaceName(name))

    private fun frame(p: Vec3) = Frame.fromZ(p, Vec3.Z, Vec3.Y)

    private inner class Cap(val centre: Vec3, val up: Vec3, val key: String, val angle: Double?) {
        private val torus = Torus(frame(centre), major, minor)
        private val dx = if (angle == null) 0.0 else minor * cos(angle)
        private val dz = if (angle == null) minor else minor * sin(angle)
        private val land = centre + up * dz
        private val end = land + up * (dx * dx / dz)
        private val cone = if (angle == null) null else Cone(Frame.fromZ(land, up, Vec3.Y), major + dx, -dz / dx)
        val tip = Vertex(end + root)

        private fun section(shape: Plane, other: Surface, a: Vertex, b: Vertex): Edge {
            val mid = (a.position + b.position) / 2.0
            val cuts = sectionNear(shape, other, mid, minor, tolerance, listOf(a.position, b.position), true)
            return along(cuts, a, b, mid)
        }

        inner class Side(i: Int) {
            private val dir = ways[i]
            private val point = centre + dir * major
            private val outerRing = major + dx
            val a = Vertex(centre + root + dir * length)
            val b = Vertex(centre + dir * outer)
            val d = Vertex(end + dir * major)
            private val outerEnd = if (cone == null) d else Vertex(land + dir * outerRing)
            private val foot = sqrt(outerRing * outerRing - major * major * s * s) - major * c
            private val turn = if (cone == null) tip else Vertex(land + root + dir * foot)
            val top = along(Circle(frame(centre), outer), a, b, (a.position + b.position) / 2.0)
            private val seam = along(Circle(Frame.fromZ(point, dir cross up), minor), b, outerEnd, (b.position + outerEnd.position) / 2.0)
            val back = along(Circle(frame(land), outerRing), outerEnd, turn, (outerEnd.position + turn.position) / 2.0)
            private val rail = section(planes[i], torus, a, turn)
            val cap = face(torus, "$key.rim$i", top, seam, back, rail)
            val bottom = cone?.let { segment(d, outerEnd) }
            val across = cone?.let { section(planes[i], it, tip, turn) }
            val endEdges = listOfNotNull(back, across, bottom)
            val profile = listOfNotNull(seam, bottom)
            val guides = listOfNotNull(rail, across)
        }

        val pair = sides.indices.map { Side(it) }
        val tail = if (cone == null) {
            segment(pair.first().d, pair.last().d)
        } else {
            section(rear, cone, pair.first().d, pair.last().d)
        }
        val stop = face(cone ?: Plane(Frame.fromZ(end, up)), key + "stop", tail, *pair.flatMap(Side::endEdges).toTypedArray())
    }

    private class Groove(val body: Body, val edge: Edge)

    private fun groove(height: Double): Groove {
        val low = Cap(Vec3.ZERO, -Vec3.Z, "low", slope)
        val high = Cap(Vec3.Z * height, Vec3.Z, "high", null)
        val edge = segment(low.tip, high.tip)
        val rear = low.pair.zip(high.pair) { a, b -> segment(a.d, b.d) }
        val back = face(Plane(Frame.fromZ(rear.first().midpoint, -Vec3.X)), "back", low.tail, high.tail, rear.first(), rear.last())
        val faces = sides.indices.flatMap { i ->
            val start = low.pair[i]
            val end = high.pair[i]
            val a = segment(start.a, end.a)
            val b = segment(start.b, end.b)
            val plane = face(planes[i], "wall$i", edge, a, *(start.guides + end.guides).toTypedArray())
            val land = face(Cylinder(frame(Vec3.ZERO), outer), "rim$i", a, b, start.top, end.top)
            val up = (Vec3.Z cross ways[i]) * sides[i]
            val cap = face(Plane(Frame.fromZ(Vec3.ZERO, up)), "side$i", b, rear[i], *(start.profile + end.profile).toTypedArray())
            listOf(plane, land, cap, start.cap, end.cap)
        }
        return Groove(Body(faces + listOf(back, low.stop, high.stop)), edge)
    }

    private fun area(): Double {
        val sector = radius * radius * asin(half / radius)
        return half * (length * c + sqrt(radius * radius - half * half)) - sector
    }

    private fun volume(height: Double): Double {
        val part = groove(height)
        val before = checkedProperties(part.body).volume
        val made = assertNotNull(TorusValley(part.body, part.edge, radius, tolerance).made("fillet"))
        val fillet = made.faces.single { it.surface is Cylinder && !it.forward }
        assertNear(radius, (fillet.surface as Cylinder).radius)
        val arcs = fillet.edges.filter { it.curve !is Line }
        assertEquals(2, arcs.size)
        for (arc in arcs) {
            val cap = made.facesOn(arc).single { it !== fillet }
            assertTrue(cap.surface is BSplineSurface)
            assertNear(1.0, cap.normalAt(arc.midpoint) dot fillet.normalAt(arc.midpoint))
        }
        val cone = made.faces.single { it.surface is Cone }
        val seam = cone.edges.single { edge -> made.facesOn(edge).any { it.surface is BSplineSurface } }
        assertTrue(seam.curve is Circle)
        val patch = made.facesOn(seam).single { it !== cone }
        for (v in listOf(seam.startVertex.position, seam.midpoint, seam.endVertex.position)) {
            assertNear(1.0, cone.normalAt(v) dot patch.normalAt(v))
        }
        val added = checkedProperties(made).volume - before
        assertTrue(added > height * area() && added < (height + 2.0 * minor) * area())
        return added
    }

    @Test
    fun aValleyFillsToTheOuterRailsAndClosesSmoothlyAtBothEnds() {
        val short = volume(2.0)
        val long = volume(4.0)
        assertNear(2.0 * area(), long - short)
    }

    @Test
    fun distantVolumesAddNoChecks() {
        val part = groove(2.0)
        fun checks(count: Int): Int {
            val others = (1..count).flatMap {
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))).orThrow().faces
            }
            val model = Body(part.body.faces + others)
            var seen = 0
            val change = TorusValley(model, part.edge, radius, tolerance) { box, margin ->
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

    @Test
    fun materialInTheOpeningBlocksTheRound() {
        val part = groove(2.0)
        val insert = Solids.box(Vec3(0.02, 0.02, 0.02), "insert", Frame.WORLD.copy(origin = root + Vec3(0.2, 0.0, 1.0))).orThrow()
        val model = Body(part.body.faces + insert.faces)
        assertNull(TorusValley(model, part.edge, radius, tolerance).made("round"))
    }
}
