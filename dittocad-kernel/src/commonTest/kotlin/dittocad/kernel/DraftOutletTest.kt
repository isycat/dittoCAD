package dittocad.kernel

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.DraftOutlet
import dittocad.kernel.construct.RoundBorders
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.circleThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftOutletTest {
    private val angle = PI / 60
    private val fit = Tolerance.DEFAULT

    @Test
    fun aTriangularShoulderExposesTheShaft() = checkShoulder(Shoulder(false), -0.000007022009, 0)

    @Test
    fun anOuterLandCarriesTheNeighbouringFlankToTheCap() = checkShoulder(Shoulder(true), -0.000221463098, 2)

    // Integrate the difference of the original and the drafted cone heights over their footprints on the cap.
    private fun checkShoulder(source: Shoulder, delta: Double, addedEdges: Int) {
        val body = source.body
        val before = MassProperties.of(body).volume
        assertEquals(emptyList(), BodyCheck.findings(body))
        val result = Shells.draft(body, setOf(source.bevel.name), angle, source.neutral).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(result))
        assertEquals(body.faces.size, result.faces.size)
        assertEquals(body.edges.size + addedEdges, result.edges.size)
        assertEquals(delta, MassProperties.of(result).volume - before, fit.linear * source.height)
        val drafted = assertNotNull(result.faceCalled(source.bevel.name))
        val cone = assertIs<Cone>(drafted.surface)
        assertTrue(source.hinge in drafted.edges)
        assertEquals(-tan(angle), cone.slope, fit.angular)
        assertTrue((cone.frame.z cross source.neutral.z).length <= fit.angular)
        assertSame(source.wall, result.faceCalled(source.wall.name))
        val other = Frame.fromZ(source.neutral.origin + Vec3.Z, Vec3.Z)
        assertNull(DraftOutlet(body, fit).drafted(source.bevel, angle, other))
    }

    @Test
    fun liftingOnlyReadsTheEdgesOfItsOwnTooth() {
        val part = Shoulder(true)
        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(part.body.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            var visited = 0
            val draft = DraftOutlet(group, fit) { edge ->
                visited++
                assertTrue(edge in part.body.edges)
                group.facesOn(edge)
            }
            val made = assertNotNull(draft.drafted(part.bevel, angle, part.neutral))
            assertSame(distant, made.faceCalled(distant.name))
            return visited
        }

        val small = reads(10)
        assertTrue(small > 0)
        assertEquals(small, reads(1000))
    }
}

private class Shoulder(private val land: Boolean) {
    val height = 1.0
    private val radius = 10.0
    private val outside = 10.05
    private val slope = if (land) 2.0 else 1.0
    private val across = if (land) 0.01 else 0.0025
    private val width = if (land) 0.0025 else 0.0
    private val rise = (outside - radius) / slope

    private fun radial(r: Double, a: Double, z: Double) = Vec3(r * cos(a), r * sin(a), z)

    private fun line(a: Vertex, b: Vertex): Edge {
        val v = b.position - a.position
        return Edge(Line(a.position, v.normalized()), 0.0, v.length, a, b)
    }

    private fun circle(z: Double, r: Double, angles: Pair<Double, Double>, a: Vertex, b: Vertex): Edge {
        val curve = Circle(Frame.WORLD.copy(origin = Vec3.Z * z), r)
        return Edge(curve, angles.first, angles.second, a, b)
    }

    private fun face(id: String, surface: Surface, edges: List<Edge>, forward: Boolean = true) =
        Face(surface, forward, listOf(closedLoop(edges, surface, forward)), FaceName(id))

    private inner class Post(p: Vec3) {
        val base = Vertex(p)
        val high = Vertex(Vec3(p.x, p.y, height))
        val side = line(base, high)
    }

    private val right = Post(radial(radius, across, 0.0))
    private val left = Post(radial(radius, -across, 0.0))
    private val tip = Post(radial(outside, width, rise))
    private val opposite = if (land) Post(radial(outside, -width, rise)) else tip

    private inner class Flank(at: Post, to: Post, sign: Double, label: String) {
        private val normal = (Vec3.Z cross (to.base.position - at.base.position)).normalized() * sign
        val frame = Frame.fromZ(at.base.position, normal)
        private val halfway = (at.base.position + to.base.position) / 2.0
        private val rise = ((halfway - Vec3.Z * halfway.z).length - radius) / slope
        private val middle = Vec3(halfway.x, halfway.y, rise)
        private val curve = circleThrough(at.base.position, middle, to.base.position)
        val foot = checkNotNull(RoundBorders(Tolerance.DEFAULT).between(curve, at.base, to.base)).edge
        val top = line(at.high, to.high)
        val face = this@Shoulder.face(label, Plane(frame), listOf(foot, at.side, top, to.side))
    }

    private val fixed = Flank(right, tip, 1.0, "fixed")
    private val other = Flank(left, opposite, -1.0, "other")
    private val foot = circle(0.0, radius, -across to across, left.base, right.base)
    private val rim = if (land) circle(rise, outside, -width to width, opposite.base, tip.base) else null
    private val back = if (land) circle(height, outside, -width to width, opposite.high, tip.high) else null
    val hinge = fixed.foot
    val wall = fixed.face
    val neutral = fixed.frame
    val bevel = face("bevel", Cone(Frame.WORLD, radius, slope), listOfNotNull(hinge, foot, other.foot, rim))

    private inner class Wrap(a: Post, b: Post, arc: Pair<Double, Double>?, index: Int) {
        val base = arc?.let { circle(0.0, radius, it, a.base, b.base) } ?: line(a.base, b.base)
        val high = arc?.let { circle(height, radius, it, a.high, b.high) } ?: line(a.high, b.high)
        private val direction = b.base.position - a.base.position
        private val plane = Plane(Frame.fromZ(a.base.position, direction cross Vec3.Z))
        val wall = face("around$index", if (arc != null) Cylinder(Frame.WORLD, radius) else plane, listOf(base, a.side, high, b.side))
    }

    private fun band(): List<Wrap> = if (land) {
        val a = Post(right.base.position + Vec3(0.5, 0.5, 0.0))
        val b = Post(left.base.position + Vec3(0.5, -0.5, 0.0))
        val tail = listOf(right, a, Post(Vec3(8.0, 1.0, 0.0)), Post(Vec3(8.0, -1.0, 0.0)), b, left)
        tail.zipWithNext().mapIndexed { i, (start, end) -> Wrap(start, end, null, i) }
    } else {
        val rear = Post(Vec3(-radius, 0.0, 0.0))
        listOf(Wrap(right, rear, across to PI, 0), Wrap(rear, left, PI to PI * 2 - across, 1))
    }

    private val band = band()
    private val cap = face("cap", Plane(Frame.WORLD), band.map { it.base } + foot, false)
    private val far = face(
        "back",
        Plane(Frame.WORLD.copy(origin = Vec3.Z * height)),
        band.map { it.high } + listOfNotNull(fixed.top, other.top, back),
    )
    private val end = if (rim != null && back != null) {
        face("tip", Cylinder(Frame.WORLD, outside), listOf(rim, tip.side, opposite.side, back))
    } else {
        null
    }
    val body = Body(listOfNotNull(wall, other.face, bevel, cap, far, end) + band.map { it.wall })
}
