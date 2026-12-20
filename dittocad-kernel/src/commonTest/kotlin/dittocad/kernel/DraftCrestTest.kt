package dittocad.kernel

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.construct.DraftCrest
import dittocad.kernel.construct.RoundBorders
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftCrestTest {
    private val piece = ThreeCrests()
    private val angle = PI / 60
    private val fit = Tolerance.DEFAULT

    @Test
    fun aDraftBeyondTheValleyContinuesTheNextFlankUnderTheCap() {
        val old = checkedProperties(piece.body).volume
        for (ridge in listOf(piece.left, piece.right)) {
            val result = Shells.draft(piece.body, setOf(ridge.tip.name), angle, ridge.hinge).orThrow()
            val plane = assertNotNull(result.faceCalled(ridge.tip.name))
            assertEquals(sin(angle), assertIs<Plane>(plane.surface).frame.z dot ridge.hinge.z, fit.angular)
            assertEquals(6, plane.edges.size)
            assertSame(ridge.outside, result.faceCalled(ridge.outside.name))
            assertNull(result.faceCalled(ridge.inside.name))
            assertEquals(piece.body.faces.size - 1, result.faces.size)
            assertSame(piece.rear, result.faceCalled(piece.rear.name))
            assertNear(0.000625177046, old - checkedProperties(result).volume)
        }
    }

    @Test
    fun theBackAndTheEndPlaneAreNotAnUprightHinge() {
        val crest = DraftCrest(piece.body, fit)
        assertNull(crest.drafted(piece.rear, angle, piece.left.hinge))
        assertNull(crest.drafted(piece.left.tip, angle, Frame.WORLD))
    }

    @Test
    fun otherCrestsAddNoContactQueries() {
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val model = Body(piece.body.faces + far)
            var seen = 0
            val crest = DraftCrest(model, fit) { edge ->
                assertTrue(edge in piece.body.edges)
                seen++
                model.facesOn(edge)
            }
            val result = assertNotNull(crest.drafted(piece.left.tip, angle, piece.left.hinge))
            assertSame(far.last(), result.faceCalled(far.last().name))
            assertTrue(seen > 0)
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }
}

internal class ThreeCrests {
    private val root = 10.0
    private val top = 10.05
    private val height = 0.5
    private val first = 0.00475
    private val last = 0.00775
    private val end = first + last
    private val slope = 2.5
    private val low = Cone(Frame.WORLD, root, slope)
    private val high = Cone(Frame.WORLD.copy(origin = Vec3.Z * height), root, -slope)
    private val borders = RoundBorders(Tolerance.DEFAULT)

    private fun face(id: String, surface: Surface, vararg edges: Edge): Face {
        val loop = closedLoop(edges.toList(), surface, true)
        return Face(surface, true, listOf(loop), FaceName(id))
    }

    private fun arc(a: Vertex, b: Vertex, radius: Double, from: Double, to: Double): Edge {
        val circle = Circle(Frame.WORLD.copy(origin = Vec3.Z * a.position.z), radius)
        return Edge(circle, from, to, a, b)
    }

    private fun seam(a: Vertex, b: Vertex, cone: Cone, plane: Plane): Edge {
        val curve = assertNotNull(borders.crossing(cone, plane, a, b))
        return assertNotNull(borders.between(curve, a, b)).edge
    }

    inner class Post(r: Double, angle: Double) {
        private val base = Vec3(r * cos(angle), r * sin(angle), 0.0)
        private val inset = (r - root) / slope
        val a = Vertex(base + Vec3.Z * inset)
        val b = Vertex(base + Vec3.Z * (height - inset))
        val side = Edge(Line(a.position, Vec3.Z), 0.0, height - 2 * inset, a, b)
    }

    private val centre = Post(root, 0.0)

    inner class Crest(sign: Double, name: String, from: Post = centre, start: Double = 0.0) {
        private val a = Post(top, start + sign * last)
        private val b = Post(top, start + sign * first)
        val outer = Post(root, start + sign * end)
        val hinge = Frame.fromZ(outer.a.position, (Vec3.Z cross (a.a.position - outer.a.position)) * sign)
        private val flank = Plane(Frame.fromZ(from.a.position, ((b.a.position - from.a.position) cross Vec3.Z) * sign))
        private val l1 = seam(a.a, outer.a, low, Plane(hinge))
        private val l2 = seam(b.a, from.a, low, flank)
        private val h1 = seam(a.b, outer.b, high, Plane(hinge))
        private val h2 = seam(b.b, from.b, high, flank)
        private val lower = if (sign > 0) arc(b.a, a.a, top, start + first, start + last) else arc(a.a, b.a, top, -last, -first)
        private val upper = if (sign > 0) arc(b.b, a.b, top, start + first, start + last) else arc(a.b, b.b, top, -last, -first)
        val base = if (sign > 0) arc(from.a, outer.a, root, start, start + end) else arc(outer.a, from.a, root, -end, 0.0)
        val cap = if (sign > 0) arc(from.b, outer.b, root, start, start + end) else arc(outer.b, from.b, root, -end, 0.0)
        val tip = face("$name.tip", Cylinder(Frame.WORLD, top), a.side, b.side, lower, upper)
        val inside = face("$name.inside", flank, from.side, l2, h2, b.side)
        val outside = face("$name.outside", Plane(hinge), outer.side, l1, h1, a.side)
        val bottom = face("$name.bottom", low, lower, l1, l2, base)
        val roof = face("$name.roof", high, upper, h1, h2, cap)
        val faces = listOf(tip, inside, outside, bottom, roof)
    }

    val left = Crest(-1.0, "left")
    val right = Crest(1.0, "right")
    val next = Crest(1.0, "next", right.outer, end)
    private val bottom = arc(next.outer.a, left.outer.a, root, 2 * end, PI * 2 - end)
    private val roof = arc(next.outer.b, left.outer.b, root, 2 * end, PI * 2 - end)
    private val base = face("base", Plane(Frame.fromZ(Vec3.ZERO, -Vec3.Z)), left.base, right.base, next.base, bottom)
    private val cap = face("cap", Plane(high.frame), left.cap, right.cap, next.cap, roof)
    val rear = face("back", Cylinder(Frame.WORLD, root), bottom, roof, left.outer.side, next.outer.side)
    val body = Body(listOf(rear, base, cap) + left.faces + right.faces + next.faces)
}
