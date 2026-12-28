package dittocad.kernel.blend

import dittocad.kernel.box
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RunAcrossCylinderTest {
    private val fit = Tolerance.DEFAULT
    private val radius = 8.0
    private val height = 0.5
    private val ball = Section.Round(1.0)
    private val slope = (Vec3.Y + Vec3.Z).normalized()

    // A flat wall tangent to a split cylinder under the lid z = y + height.
    private val tip = Vertex(Vec3.X * radius)
    private val corner = Vertex(tip.position + Vec3.Z * height)
    private val low = Vertex(tip.position - Vec3.Z * radius)
    private val turn = Vertex(Vec3.Y * radius)
    private val base = Vertex(turn.position - Vec3.Z * radius)
    private val top = Vertex(turn.position + Vec3.Z * (radius + height))
    private val back = Vertex(corner.position - slope * radius)
    private val foot = Vertex(Vec3(radius, back.position.y, low.position.z))
    private val short = segment(tip, corner)
    private val straight = segment(low, tip)
    private val rim = segment(back, corner)
    private val cut = Ellipse(Frame(Vec3.Z * height, slope, -Vec3.X), radius * sqrt(2.0), radius)
    private val curved = Edge(cut, -PI / 2, 0.0, corner, top)
    private val barrel = Cylinder(Frame.WORLD, radius)

    // The contact is just past zero, on the second turn of this edge's parameter.
    private val start = 2 * PI - PI / 32
    private val zero = Vec3(cos(start), -sin(start), 0.0)
    private val circle = Circle(Frame.fromZ(Vec3.ZERO, Vec3.Z, zero), radius)
    private val seam = Edge(circle, start, start + PI / 2, tip, turn)

    private fun face(name: String, surface: Surface, vararg edges: Edge): Face =
        Face(surface, true, listOf(closedLoop(edges.toList(), surface, true)), FaceName(name))

    private val wall = face("wall", Plane(Frame.fromZ(tip.position, Vec3.X)), straight, short, rim, segment(back, foot), segment(foot, low))
    private val lid = face("lid", Plane(Frame(Vec3.Z * height, Vec3.X, slope)), rim, curved, segment(top, back))
    private val upper = face("upper", barrel, short, seam, segment(turn, top), curved)
    private val bottom = Edge(Circle(Frame.WORLD.copy(origin = -Vec3.Z * radius), radius), 0.0, PI / 2, low, base)
    private val lower = face("lower", barrel, straight, seam, segment(turn, base), bottom)

    @Test
    fun theBallCrossesTheLowerCylinderAndLeavesOnTheWrappedSeam() {
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius + 2.0 * it), "other$it").faces }
            val body = Body(listOf(wall, lid, upper, lower) + others)
            val turns = body.turnsAt(tip)
            val uses = body.usesOf.getValue(curved)
            val before = BlendWork.balls
            val a = Sweep(rim, lid, wall, ball, fit).ending
            val b = RollingBall(curved, uses, ball, "round", fit).ending
            val across = RunAcross(a, b, short, turns, { FaceName("bridge") }, fit)
            checkBridge(assertNotNull(across.joint()))
            BlendWork.balls - before
        }
        assertEquals(listOf(1L, 1L), counts)
    }

    private fun checkBridge(joint: Joint) {
        val past = assertNotNull(joint.past)
        assertEquals(setOf(short), past.gone)
        val drop = ball.radius * sqrt(2.0) - height
        val entered = past.ends.getValue(straight).position
        val left = past.ends.getValue(seam).position
        val sine = drop / (radius - ball.radius)
        val expected = Vec3(sqrt(1.0 - sine * sine), sine, 0.0) * radius
        assertTrue(entered.distanceTo(tip.position - Vec3.Z * drop) <= fit.linear)
        assertTrue(left.distanceTo(expected) <= fit.linear)
        assertTrue(circle.parameter(left) < seam.start)
        val bridge = joint.corners.single()
        val pipe = assertIs<Pipe>(bridge.surface)
        assertIs<Ellipse>(pipe.spine)
        assertEquals(ball.radius, pipe.radius)
        assertEquals(4, bridge.edges.size)
        val onWall = past.links.getValue(lower).single()
        val onLid = joint.links.getValue(lid).single()
        assertTrue(abs(barrel.signedDistance(onWall.midpoint)) <= fit.linear)
        assertTrue(abs(lid.surface.signedDistance(onLid.midpoint)) <= fit.linear)
        listOf(rim, curved).forEach { edge ->
            val arc = joint.blendEnds.getValue(edge).single()
            assertTrue(arc in bridge.edges)
            assertEquals(ball.radius, assertIs<Circle>(arc.curve).radius)
            assertTrue(abs(pipe.signedDistance(arc.midpoint)) <= fit.linear)
        }
    }
}
