package dittocad.kernel

import dittocad.kernel.construct.BoreRow
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CrossingCoveTest {
    private val radius = 7.0
    private val size = 0.8
    private val root = 0.3
    private val boss = 3.5
    private val depth = 2.0
    private val at = Vec3.X * 11.5
    private val picked = FaceName("lip")
    private val fit = Tolerance.DEFAULT

    private fun circle(p: Vec3, r: Double): Edge {
        val path = Circle(Frame.WORLD.copy(origin = p), r)
        val v = Vertex(path.point(0.0))
        return Edge(path, 0.0, 2 * PI, v, v)
    }

    private fun loop(edge: Edge, forward: Boolean) = Loop(listOf(Coedge(edge, forward)))

    private fun foot(split: Boolean): Loop {
        val whole = circle(at, boss + root)
        if (!split) return loop(whole, true)
        val path = whole.curve
        val lo = PI / 2
        val hi = lo + PI
        val a = Vertex(path.point(lo))
        val b = Vertex(path.point(hi))
        val near = Edge(path, lo, hi, a, b)
        val far = Edge(path, hi, hi + PI, b, a)
        return Loop(listOf(Coedge(near, true), Coedge(far, true)))
    }

    private fun plate(split: Boolean = false): Body {
        val stock = box(40.0, 30.0, depth, Vec3(-20.0, -15.0, -depth), "base")
        val upper = assertNotNull(stock.faceNamed(FaceName("base.top")))
        val lower = assertNotNull(stock.faceNamed(FaceName("base.bottom")))
        val mouth = circle(Vec3.ZERO, radius + root)
        val rail = circle(-Vec3.Z * root, radius)
        val exit = circle(-Vec3.Z * depth, radius)
        val foot = foot(split)
        val side = circle(at + Vec3.Z * root, boss)
        val rim = circle(at + Vec3.Z * depth, boss)
        val shelf = upper.withLoops(upper.loops + loop(mouth, false) + foot.reversed())
        val floor = lower.withLoops(lower.loops + loop(exit, true))
        val bore = Face(Cylinder(Frame.WORLD, radius), false, listOf(loop(rail, true), loop(exit, false)), FaceName("bore"))
        val round = Torus(Frame.WORLD.copy(origin = -Vec3.Z * root), radius + root, root, 0.0)
        val lip = Face(round, true, listOf(loop(mouth, true), loop(rail, false)), picked)
        val torus = Torus(Frame.WORLD.copy(origin = at + Vec3.Z * root), boss + root, root, 0.0)
        val cove = Face(torus, false, listOf(foot, loop(side, false)), FaceName("cove"))
        val post = Cylinder(Frame.WORLD.copy(origin = at), boss)
        val wall = Face(post, true, listOf(loop(side, true), loop(rim, false)), FaceName("post"))
        val top = Face(Plane(Frame.WORLD.copy(origin = at + Vec3.Z * depth)), true, listOf(loop(rim, true)), FaceName("cap"))
        return Body(stock.faces - upper - lower + listOf(shelf, floor, bore, lip, cove, wall, top))
    }

    @Test
    fun theBoreRollsOverTheRootOfThePostWithoutChangingItsRadius() {
        val body = plate()
        val before = checkedProperties(body).volume
        val made = Rounds.resize(body, setOf(picked), size).orThrow()
        val after = checkedProperties(made).volume
        val wing = made.facesAnswering(picked).single { it.surface is Pipe }
        val channel = wing.surface as Pipe
        assertEquals(size, channel.radius)
        val cove = assertNotNull(body.faceNamed(FaceName("cove")))
        assertSame(cove.surface, made.faceNamed(cove.name)?.surface)
        assertSame(body.faceNamed(FaceName("post")), made.faceNamed(FaceName("post")))
        assertEquals(2, made.facesAnswering(picked).size)
        for (edge in wing.edges) {
            val other = made.facesOn(edge).single { it !== wing }
            val p = edge.midpoint
            assertEquals(1.0, wing.normalAt(p) dot other.normalAt(p), fit.angular)
        }
        // Integral of height times projected area over the ring, the rolling sector and the trimmed root.
        assertEquals(5.334884313546376, before - after, fit.linear)
    }

    @Test
    fun onlyTheCrossedArcSplitsAtBothContacts() {
        val body = plate(split = true)
        val before = assertNotNull(body.faceNamed(FaceName("cove")))
        val made = Rounds.resize(body, setOf(picked), size).orThrow()
        val after = assertNotNull(made.faceNamed(before.name))
        assertEquals(2, after.edges.count { it in before.edges })
        assertEquals(5, after.edges.size)
        assertEquals(5.334884313546376, checkedProperties(body).volume - checkedProperties(made).volume, fit.linear)
    }

    @Test
    fun aLargerInwardMoveKeepsBothBoreContacts() {
        val body = plate()
        val round = assertNotNull(Rounds.roundOf(body, picked))
        val next = round.radiusMovedBy(-0.5)
        val made = Rounds.resize(body, setOf(picked), next, alone = true).orThrow()
        val faces = made.facesAnswering(picked)
        assertEquals(2, faces.size)
        assertEquals(next, faces.mapNotNull { it.surface as? Torus }.single().minor, fit.linear)
        assertEquals(next, faces.mapNotNull { it.surface as? Pipe }.single().radius, fit.linear)
        assertEquals(21.214770428219843, checkedProperties(body).volume - checkedProperties(made).volume, fit.linear)
    }

    @Test
    fun aDistantShellSuppliesNoContacts() {
        val body = plate()
        val rim = assertNotNull(body.faceNamed(picked))
        assertNull(BoreRow(body, root, fit).crossing(rim))
        val seen = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (22.0 + it * 2.0), "box$it").faces }
            val stock = Body(body.faces + far)
            var visited = 0
            val row = BoreRow(stock, size, fit) { bounds, margin ->
                stock.edgesMeeting(bounds, margin).also { visited += it.size }
            }
            assertNotNull(row.crossing(rim))
            visited
        }
        assertTrue(seen.first() > 0)
        assertEquals(seen.first(), seen.last())
    }
}
