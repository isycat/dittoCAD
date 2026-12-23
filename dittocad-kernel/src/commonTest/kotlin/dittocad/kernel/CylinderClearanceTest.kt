package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.wholeHopsOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.missesRoll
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
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CylinderClearanceTest {
    private val rim = 8.0
    private val wall = Cylinder(Frame.WORLD, 22.0)
    private val cosine = 0.8
    private val half = acos(cosine)
    private val high = Frame(Vec3.Z * rim, Vec3.X, Vec3.Y)
    private val fit = Tolerance.DEFAULT
    private val radius = 20.0

    // A circular quadrant turned about the wall axis, from the top of the rim to a point on the axis.
    private fun patch(): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val circle = Circle(high, rim)
        val top = listOf(circle.point(-half), high.origin + Vec3.X * (rim / cosine), circle.point(half))
        val points = listOf(top, List(top.size) { high.origin }, List(top.size) { Vec3.ZERO })
        val weights = listOf(1.0, sqrt(0.5), 1.0).map { listOf(it, it * cosine, it) }
        return BSplineSurface(2, 2, knots, knots, points, weights)
    }

    @Test
    fun offsetOfTheQuadrantStaysOutsideTheCentreCylinderOnlyForTheLargerBall() {
        val face = patch()
        assertTrue(face.missesRoll(wall, radius, fit))
        // At radius 12 the centre radius is 10, between 8 and 12 on the offset.
        assertFalse(face.missesRoll(wall, 12.0, fit))
        // With the smaller wall, the ball touches the quadrant at a centre radius of 7 before the offset folds.
        assertFalse(face.missesRoll(Cylinder(Frame.WORLD, 13.0), 6.0, fit))
        assertFalse(face.missesRoll(wall, -radius, fit))
        assertFalse(face.missesRoll(wall, wall.radius - rim, fit))
    }

    @Test
    fun aPatchFarAlongTheAxisStillMeetsTheCentreCylinder() {
        val frame = Frame(Vec3.ZERO, Vec3(-0.8, 0.6, 0.0), Vec3.Z)
        val tube = Cylinder(frame, 10.0)
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val middle = Vec3(180000.4, 240002.2, 0.0)
        val span = frame.x * (5 * fit.linear)
        val rows = listOf(middle - span, middle + span).map { listOf(it - frame.y, it + frame.y) }
        val sheet = BSplineSurface(1, 1, knots, knots, rows)
        assertFalse(sheet.missesRoll(tube, 9.0, fit))
    }

    private fun arc(r: Double, frame: Frame): Edge {
        val circle = Circle(frame, r)
        return Edge(circle, -half, half, Vertex(circle.point(-half)), Vertex(circle.point(half)))
    }

    private fun join(a: Vertex, b: Vertex): Coedge {
        val along = b.position - a.position
        return Coedge(Edge(Line(a.position, along.normalized()), 0.0, along.length, a, b), true)
    }

    private fun strip(a: Edge, b: Edge): List<Loop> = listOf(
        Loop(listOf(Coedge(a, true), join(a.endVertex, b.endVertex), Coedge(b, false), join(b.startVertex, a.startVertex))),
    )

    private fun balls(count: Int): Long {
        val edge = arc(wall.radius, high)
        val valley = arc(rim, high)
        val low = arc(wall.radius, Frame(Vec3.Z * -wall.radius, Vec3.X, Vec3.Y))
        val side = Face(wall, true, strip(low, edge), FaceName("wall"))
        val top = Face(Plane(high), true, strip(edge, valley), FaceName("top"))
        val end = Vertex(Vec3.ZERO)
        fun down(from: Vertex): Coedge {
            val out = from.position - high.origin
            val circle = Circle(Frame(out, out.normalized(), Vec3.Z), rim)
            return Coedge(Edge(circle, PI / 2, PI, from, end), true)
        }
        val loop = Loop(listOf(Coedge(valley, true), down(valley.endVertex), down(valley.startVertex).reversed()))
        val inside = Face(patch(), false, listOf(loop), FaceName("inside"))
        val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (wall.radius * (it + 1)), "other$it").faces }
        val body = Body(listOf(side, top, inside) + others)
        val before = BlendWork.balls
        assertTrue(body.wholeHopsOf(listOf(edge), radius, "round", fit).isEmpty())
        return BlendWork.balls - before
    }

    @Test
    fun onlyTheBallOnTheTwoOriginalFacesIsRolled() {
        assertEquals(1L, balls(10))
        assertEquals(1L, balls(1000))
    }
}
