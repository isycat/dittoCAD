package dittocad.kernel

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.CrestLand
import dittocad.kernel.construct.DraftValley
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
import dittocad.kernel.topology.over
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

class RaisedValleyTest {
    private val fit = Tolerance.DEFAULT
    private val angle = PI / 60
    private val wheel = ToothedWheel(0.5)

    @Test
    fun reachingBothCrestsJoinsTheTwoPairsOfBevels() {
        val raised = Shells.moveFace(wheel.body, wheel.strip.name, wheel.depth, fit).orThrow()
        verify(wheel, raised, 0.000770034450)
        val strip = assertNotNull(raised.faceCalled(wheel.strip.name))
        assertEquals(wheel.outside, assertIs<Cylinder>(strip.surface).radius, fit.linear)
        assertEquals(wheel.body.faces.size - 4, raised.faces.size)
        assertNull(raised.faceCalled(wheel.left.flank.name))
        assertNull(raised.faceCalled(wheel.right.flank.name))
        assertSame(raised.faceNamed(wheel.left.front.name), assertNotNull(raised.faceNamed(wheel.right.front.name)))
        assertSame(raised.faceNamed(wheel.left.back.name), assertNotNull(raised.faceNamed(wheel.right.back.name)))
        for (ridge in listOf(wheel.left, wheel.right)) {
            assertTrue(ridge.tip.side in strip.edges)
            assertSame(ridge.outside, raised.faceCalled(ridge.outside.name))
        }
    }

    @Test
    fun liftingOnlyToOneSideOfTheCrestsNeedsAnotherTrim() {
        val land = CrestLand(wheel.body, fit)
        val gap = 2 * fit.over(wheel.body).linear
        assertNull(land.moved(wheel.strip, wheel.depth - gap))
        assertNull(land.moved(wheel.strip, wheel.depth + gap))
        assertNull(land.moved(wheel.strip, -wheel.depth))
    }

    @Test
    fun draftingAboutEitherFlankPreservesItsUpright() {
        for (side in listOf(wheel.left, wheel.right)) {
            val result = draft(wheel, side.neutral)
            verify(wheel, result, 0.000013996624)
            val band = assertNotNull(result.faceCalled(wheel.strip.name))
            val normal = assertIs<Plane>(band.surface).frame.z
            assertEquals(sin(angle), normal dot side.neutral.z, fit.angular)
            assertTrue(side.root.side in band.edges)
            assertSame(side.flank, result.faceCalled(side.flank.name))
        }
    }

    @Test
    fun draftingFromTheCapStopsInsideOrCrossesBothCrests() {
        fun check(part: ToothedWheel, expected: Double, count: Int) {
            val result = draft(part, part.neutral)
            verify(part, result, expected)
            val band = assertNotNull(result.faceCalled(part.strip.name))
            val cone = assertIs<Cone>(band.surface)
            assertEquals(-tan(angle), cone.slope, fit.angular)
            assertTrue(part.hinge in band.edges)
            assertEquals(count, band.edges.size)
        }

        check(wheel, 0.000114245179, 4)
        check(ToothedWheel(1.5), 0.001862974577, 6)
    }

    private fun draft(part: ToothedWheel, neutral: Frame) = Shells.draft(part.body, setOf(part.strip.name), angle, neutral, fit).orThrow()

    // Integrate each radius times the angular interval and the axial distance left by the two bevels.
    private fun verify(part: ToothedWheel, result: Body, expected: Double) {
        assertEquals(emptyList(), BodyCheck.findings(part.body))
        assertEquals(emptyList(), BodyCheck.findings(result))
        val delta = MassProperties.of(result).volume - MassProperties.of(part.body).volume
        assertEquals(expected, delta, fit.linear * part.height)
        assertSame(part.rear, result.faceCalled(part.rear.name))
    }

    @Test
    fun bothOperationsReadOnlyIncidentEdges() {
        fun counts(n: Int): Pair<Int, Int> {
            val other = List(n) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(wheel.body.faces + other.flatMap { it.faces })
            val far = other.last().faces.last()
            fun count(apply: ((Edge) -> List<Face>) -> Body?): Int {
                var visited = 0
                val result = assertNotNull(
                    apply { edge ->
                        assertTrue(edge in wheel.body.edges)
                        visited++
                        group.facesOn(edge)
                    },
                )
                assertSame(far, result.faceCalled(far.name))
                assertTrue(visited > 0)
                return visited
            }
            val move = count { CrestLand(group, fit, it).moved(wheel.strip, wheel.depth) }
            val draft = count { DraftValley(group, fit, it).drafted(wheel.strip, angle, wheel.neutral) }
            return move to draft
        }

        assertEquals(counts(10), counts(1000))
    }
}

internal class ToothedWheel(val height: Double, extra: Int = 0) {
    private val radius = 10.0
    val outside = 10.05
    val depth = outside - radius
    private val halfWidth = 0.0025
    private val centre = 0.003
    private val front = Cone(Frame.WORLD, radius, 1.0)
    private val back = Cone(Frame.WORLD.copy(origin = Vec3.Z * height), radius, -1.0)
    private val cylinder = Cylinder(Frame.WORLD, radius)
    val neutral = Frame.fromZ(Vec3.ZERO, -Vec3.Z)

    private fun face(id: String, surface: Surface, vararg edges: Edge): Face {
        val loop = closedLoop(edges.toList(), surface, true)
        return Face(surface, true, listOf(loop), FaceName(id))
    }

    private fun arc(a: Vertex, b: Vertex, angle: Double, end: Double): Edge {
        val circle = Circle(Frame.WORLD.copy(origin = Vec3.Z * a.position.z), radius)
        return Edge(circle, angle, end, a, b)
    }

    private fun cut(a: Vertex, b: Vertex, axis: Double): Edge {
        val halfway = (a.position + b.position) / 2.0
        val rise = (halfway - Vec3.Z * halfway.z).length - radius
        val middle = Vec3(halfway.x, halfway.y, a.position.z + axis * rise)
        val circle = circleThrough(a.position, middle, b.position)
        return checkNotNull(RoundBorders(Tolerance.DEFAULT).between(circle, a, b)).edge
    }

    inner class Post(r: Double, angle: Double, inset: Double = 0.0) {
        private val base = Vec3(r * cos(angle), r * sin(angle), 0.0)
        val a = Vertex(base + Vec3.Z * inset)
        val b = Vertex(base + Vec3.Z * (height - inset))
        val side = Edge(Line(a.position, Vec3.Z), 0.0, height - 2 * inset, a, b)
    }

    inner class Ridge(sign: Double, prefix: String, centre: Double) {
        val inner = centre - halfWidth
        val outer = centre + halfWidth
        val root = Post(radius, sign * inner)
        val tip = Post(this@ToothedWheel.outside, sign * centre, depth)
        val heel = Post(radius, sign * outer)
        private val radial = tip.a.position - root.a.position
        private val over = tip.a.position - heel.a.position
        val neutral = Frame.fromZ(root.a.position, (radial cross Vec3.Z) * sign)
        private val rear = Frame.fromZ(heel.a.position, (Vec3.Z cross over) * sign)
        private val a = cut(root.a, tip.a, 1.0)
        private val b = cut(heel.a, tip.a, 1.0)
        private val c = cut(root.b, tip.b, -1.0)
        private val d = cut(heel.b, tip.b, -1.0)
        val low = if (sign > 0) arc(root.a, heel.a, inner, outer) else arc(heel.a, root.a, -outer, -inner)
        val high = if (sign > 0) arc(root.b, heel.b, inner, outer) else arc(heel.b, root.b, -outer, -inner)
        val flank = face("$prefix.flank", Plane(neutral), root.side, a, c, tip.side)
        val outside = face("$prefix.outside", Plane(rear), heel.side, b, d, tip.side)
        val front = face("$prefix.front", this@ToothedWheel.front, low, a, b)
        val back = face("$prefix.back", this@ToothedWheel.back, high, c, d)
        val faces = listOf(flank, outside, front, back)
    }

    val left = Ridge(-1.0, "left", centre)
    val right = Ridge(1.0, "right", centre)
    val ridges = listOf(left, right) + (1..extra).map { Ridge(1.0, "extra$it", (2 * it + 1) * centre) }

    inner class Valley(before: Ridge, after: Ridge) {
        private val initial = before === left
        private val from = if (initial) left.root else before.heel
        private val start = if (initial) -left.inner else before.outer
        val base = arc(from.a, after.root.a, start, after.inner)
        val cap = arc(from.b, after.root.b, start, after.inner)
        val face = this@ToothedWheel.face("gap.${after.flank.name}", cylinder, base, cap, from.side, after.root.side)
    }

    private val valleys = ridges.zipWithNext { a, b -> Valley(a, b) }
    val strip = valleys.first().face
    val hinge = valleys.first().base
    private val last = ridges.last()
    private val low = arc(last.heel.a, left.heel.a, last.outer, PI * 2 - left.outer)
    private val high = arc(last.heel.b, left.heel.b, last.outer, PI * 2 - left.outer)
    private val bases = valleys.map { it.base } + low + ridges.map { it.low }
    private val caps = valleys.map { it.cap } + high + ridges.map { it.high }
    private val bottom = face("cap", Plane(neutral), *bases.toTypedArray())
    private val top = face("far", Plane(back.frame), *caps.toTypedArray())
    val rear = face("rear", cylinder, low, high, left.heel.side, last.heel.side)
    val body = Body(valleys.map { it.face } + listOf(rear, bottom, top) + ridges.flatMap { it.faces })
}
