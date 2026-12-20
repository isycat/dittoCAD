package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgesWeighed
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FilletAtSeamTest {
    private val width = 4.0
    private val height = 4.0
    private val length = 3.0
    private val slope = 1.0 / height
    private val radius = 0.5
    private val area = radius * radius * (1.0 - PI / 4.0)
    private val moment = radius * radius * radius * (5.0 / 6.0 - PI / 4.0)
    private val lower = ring(0.0)
    private val upper = ring(height)
    private val bottom = lower.indices.map { line(lower[it], lower[(it + 1) % lower.size]) }
    private val top = upper.indices.map { line(upper[it], upper[(it + 1) % upper.size]) }
    private val posts = lower.indices.map { line(lower[it], upper[it]) }

    private fun ring(z: Double) = listOf(
        Vertex(Vec3(-length, z / 2, z)),
        Vertex(Vec3(slope * z, 0.0, z)),
        Vertex(Vec3(length, 0.0, z)),
        Vertex(Vec3(length, width, z)),
        Vertex(Vec3(-length, width, z)),
    )

    private fun line(a: Vertex, b: Vertex): Coedge {
        val d = b.position - a.position
        return Coedge(Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b), true)
    }

    private fun wall(i: Int): Face {
        val j = (i + 1) % lower.size
        val path = Loop(listOf(bottom[i], posts[j], top[i].reversed(), posts[i].reversed()))
        val a = lower[i].position
        val b = lower[j].position
        val c = upper[i].position
        val d = upper[j].position
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val surface = if (i < 2) {
            // The trim bounds the wall. Its plane extends under the whole oblique cut.
            val left = if (i == 1) listOf(Vec3(-length, 0.0, a.z), Vec3(-length, 0.0, c.z)) else listOf(a, c)
            BSplineSurface(1, 1, knots, knots, listOf(left, listOf(b, d)))
        } else {
            Plane(Frame.fromZ(a, (b - a) cross (c - a)))
        }
        return Face(surface, true, listOf(path), FaceName("wall$i"))
    }

    private fun floor(edges: List<Coedge>, name: String) = Face(Plane(Frame.WORLD), false, listOf(Loop(edges).reversed()), FaceName(name))

    private fun plate(base: List<Face> = listOf(floor(bottom, "floor"))): Body {
        val plane = Plane(Frame.WORLD.copy(origin = Vec3.Z * height))
        val lid = Face(plane, true, listOf(Loop(top)), FaceName("lid"))
        return Body(lower.indices.map(::wall) + base + lid)
    }

    @Test
    fun aSkewSeamStopsAtTheTwoContactsOfOneBall() {
        val part = plate()
        val before = checkedProperties(part).volume
        val rounded = Blends.fillet(part, listOf(bottom[1].edge), radius, "round").orThrow()
        val after = checkedProperties(rounded).volume
        // The end plane is x = slope (y + z).
        assertNear(length * area - 2 * slope * moment, before - after)
        val unselected = assertNotNull(rounded.faceCalled(FaceName("wall0")))
        assertTrue(bottom[0].edge in unselected.edges)
        assertSame(part.faceCalled(FaceName("lid")), rounded.faceCalled(FaceName("lid")))
    }

    @Test
    fun twoSeamsSetTheEndPlane() {
        val diagonal = line(lower[1], lower[4])
        val left = floor(listOf(bottom[0], diagonal, bottom[4]), "left")
        val right = floor(listOf(bottom[1], bottom[2], bottom[3], diagonal.reversed()), "right")
        val part = plate(listOf(left, right))
        val before = checkedProperties(part).volume
        val rounded = Blends.fillet(part, listOf(bottom[1].edge), radius, "round").orThrow()
        val after = checkedProperties(rounded).volume
        // The second seam runs to the far corner at x = -length, y = width.
        assertNear(length * area - (slope - length / width) * moment, before - after)
        assertSame(part.faceCalled(FaceName("lid")), rounded.faceCalled(FaceName("lid")))
    }

    @Test
    fun unrelatedBoxesAddNoBoundaryChecks() {
        val part = plate()
        fun visits(count: Int): Long {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(part.faces + others)
            val before = EdgesWeighed.count
            val rounded = Blends.fillet(model, listOf(bottom[1].edge), radius, "round").orThrow()
            assertSame(others.last(), rounded.faceCalled(others.last().name))
            return EdgesWeighed.count - before
        }
        val small = visits(10)
        assertTrue(small > 0)
        assertEquals(small, visits(1000))
    }
}
