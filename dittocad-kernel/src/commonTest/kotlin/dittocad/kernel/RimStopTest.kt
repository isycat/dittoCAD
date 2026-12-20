package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.RimStop
import dittocad.kernel.construct.RoundBorders
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RimStopTest {
    private val distance = 0.5
    private val part = SlopingEnd()
    private val tolerance = Tolerance.DEFAULT

    @Test
    fun onlyTheSelectedArcIsChamfered() {
        val before = checkedProperties(part.body).volume
        val made = Blends.chamfer(part.body, listOf(part.rim), distance, "cut").orThrow()
        // The triangle less the elliptical segment in each normal section, integrated along the arc.
        assertEquals(0.215612174, before - checkedProperties(made).volume, tolerance.linear * before)
        assertEquals(part.body.faces.size + 3, made.faces.size)
        val bevel = assertNotNull(made.faceCalled(FaceName("cut[round|top]")))
        assertEquals(4, bevel.edges.size)
        assertTrue(part.near.all { it in made.edges })
        assertNull(RimStop(part.body, tolerance).made(part.rim, part.height, "cut"))
    }

    @Test
    fun aTighterArcStillStopsAtItsTangencies() {
        val tight = SlopingEnd(0.475, 1 / sqrt(3.0), 70 * PI / 180)
        val before = checkedProperties(tight.body).volume
        val made = Blends.chamfer(tight.body, listOf(tight.rim), distance, "cut").orThrow()
        assertEquals(0.080910701, before - checkedProperties(made).volume, tolerance.linear * before)
        assertTrue(tight.near.all { it in made.edges })
    }

    @Test
    fun aStraightEdgeOrAnEndWithoutTangencyKeepsTheUsualPath() {
        val stop = RimStop(part.body, tolerance)
        assertNull(stop.made(part.near.first(), distance, "cut"))
        assertNull(stop.made(part.rim, 0.0, "cut"))
        val square = SlopingEnd(slope = 0.0)
        checkedProperties(square.body)
        assertNull(RimStop(square.body, tolerance).made(square.rim, distance, "cut"))
        val sharp = SlopingEnd(runout = 0.2)
        checkedProperties(sharp.body)
        assertNull(RimStop(sharp.body, tolerance).made(sharp.rim, distance, "cut"))
    }

    @Test
    fun theTwoEndsCostTheSameWithDistantBodies() {
        fun visits(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(10.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(part.body.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            var visited = 0
            val stop = RimStop(group, tolerance) {
                visited++
                assertTrue(it === part.rim.startVertex || it === part.rim.endVertex)
                group.edgesEnding(it)
            }
            val made = assertNotNull(stop.made(part.rim, distance, "cut"))
            assertSame(distant, made.faceCalled(distant.name))
            return visited
        }
        assertEquals(2, visits(10))
        assertEquals(2, visits(1000))
    }
}

private class SlopingEnd(val radius: Double = 1.0, val slope: Double = 0.5, val turn: Double = PI / 2, runout: Double = 0.0) {
    val height = 5.0
    private val wall = Cylinder(Frame.WORLD, radius)
    private val top = Plane(Frame.fromZ(Vec3.Z * height, Vec3(-slope, 0.0, 1.0).normalized()))
    private val borders = RoundBorders(Tolerance.DEFAULT)

    private fun line(a: Vertex, b: Vertex): Coedge {
        val step = b.position - a.position
        return Coedge(Edge(Line(a.position, step.normalized()), 0.0, step.length, a, b), true)
    }

    private inner class Rail(x: Double, y: Double) {
        val low = Vertex(Vec3(x, y, 0.0))
        val high = Vertex(Vec3(x, y, height + slope * x))
        val up = line(low, high)
    }

    private val rails = listOf(
        Rail(radius + runout, -1.0),
        Rail(radius, 0.0),
        Rail(radius * cos(turn), radius * sin(turn)),
        Rail(radius * cos(turn) - sin(turn), radius * sin(turn) + cos(turn)),
        Rail(-1.0, 3.0),
        Rail(3.0, 3.0),
        Rail(3.0, -1.0),
    )

    private inner class Side(a: Rail, b: Rail, index: Int) {
        private val curved = index == 1
        val low = if (curved) {
            Coedge(Edge(Circle(Frame.WORLD, wall.radius), 0.0, turn, a.low, b.low), true)
        } else {
            line(a.low, b.low)
        }
        val high = if (curved) {
            val curve = (intersect(top, wall, Tolerance.DEFAULT) as SurfaceIntersection.Curves).curves.single()
            assertNotNull(borders.between(curve, a.high, b.high))
        } else {
            line(a.high, b.high)
        }
        private val normal = Vec3.Z cross (b.low.position - a.low.position)
        private val support = if (curved) wall else Plane(Frame.fromZ(a.low.position, normal.normalized()))
        private val label = FaceName(if (curved) "round" else "wall$index")
        private val loop = Loop(listOf(low, b.up, high.reversed(), a.up.reversed())).reversed()
        val face = Face(support, !curved, listOf(loop), label)
    }

    private val sides = (rails + rails.first()).zipWithNext().mapIndexed { i, (a, b) -> Side(a, b, i) }
    private val floor = Face(Plane(Frame.WORLD), false, listOf(Loop(sides.map { it.low })), FaceName("base"))
    private val roof = Face(top, true, listOf(Loop(sides.map { it.high }).reversed()), FaceName("top"))
    val body = Body(sides.map { it.face } + listOf(floor, roof))
    val rim = sides[1].high.edge
    val near = listOf(sides[0].high.edge, sides[2].high.edge)
}
