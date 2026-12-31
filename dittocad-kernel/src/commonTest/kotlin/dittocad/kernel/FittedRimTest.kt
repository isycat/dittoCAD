package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.TurnedSections
import dittocad.kernel.construct.fittedNeighbours
import dittocad.kernel.construct.restoreFittedRounds
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FittedRimTest {
    private val fit = Tolerance.DEFAULT
    private val height = 12.0
    private val radius = 8.0
    private val back = 2.0
    private val stock = cylinder(radius, height)
    private val rim = stock.edges.single { it.midpoint.z == height && it.curve is Circle }
    private val rounded = Blends.fillet(stock, listOf(rim), back, "rim").orThrow()

    private fun spline(): BSplineSurface {
        val unit = Circle(Frame.WORLD, 1.0)
        val ring = unit.asSpline(0.0, 2 * PI, fit.linear)
        val turn = unit.asSpline(0.0, PI / 2, fit.linear)
        val net = ring.points.map { radial ->
            turn.points.map { point ->
                radial * (radius - back + point.x * back) + Vec3.Z * (height - back + point.y * back)
            }
        }
        val weights = checkNotNull(ring.weights).map { w -> checkNotNull(turn.weights).map { it * w } }
        return BSplineSurface(ring.degree, turn.degree, ring.knots, turn.knots, net, weights)
    }

    private val file = Body(rounded.faces.map { if (it.surface is Torus) Face(spline(), true, it.loops, it.name) else it })
    private val chain = Rounds.withSwept(rounded)
    private val picked = chain.single().face
    private val sharp = Rounds.remove(rounded, setOf(picked)).orThrow()

    private fun seamed(): Body {
        val rim = checkNotNull(file.faceCalled(picked))
        val (top, side) = rim.loops.map { it.coedges.single() }.sortedByDescending { it.startVertex.position.z }
        val centre = Vec3(radius - back, 0.0, height - back)
        val arc = Circle(Frame(centre, Vec3.X, Vec3.Z), back).asSpline(0.0, PI / 2, fit.linear)
        val seam = Coedge(Edge(arc, 0.0, PI / 2, side.endVertex, top.startVertex), true)
        val boundary = Loop(listOf(side, seam, top, seam.reversed()))
        val patch = Face(rim.surface, rim.forward, listOf(boundary), rim.name)
        return Body(file.faces.map { if (it === rim) patch else it })
    }

    @Test
    fun aClosedRailNeverGivesTheRadiusOfTheSection() {
        val body = seamed()
        val turn = Transform.rotation(Vec3(1.0, 2.0, -3.0), PI / 3)
        val mirror = Transform.reflection(Vec3.ZERO, Vec3.X)
        for (pose in listOf(Transform.IDENTITY, turn, mirror, Transform.translation(Vec3.Z * 1000.0))) {
            val part = body.transformed(pose)
            val face = checkNotNull(part.faceCalled(picked))
            val section = checkNotNull(face.swept)
            assertNear(back, section.radius)
            assertNear(PI / 2, section.sweep)
            assertTrue(!section.ends.single().isClosed)
            assertNear(back, checkNotNull(Rounds.roundOf(part, picked)).radius)
        }
    }

    @Test
    fun onlyThePickedRimNeedsItsSectionsRead() {
        fun readings(count: Int): Long {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius + it * back), "box$it").faces }
            val body = Body(seamed().faces + others)
            val before = RoundWork.sweeps
            assertNear(back, checkNotNull(Rounds.roundOf(body, picked)).radius)
            return RoundWork.sweeps - before
        }
        val small = readings(10)
        assertTrue(small > 0)
        assertEquals(small, readings(1_000))
    }

    @Test
    fun aFittedRimKeepsItsSurfaceAndTrimsWhenPutBack() {
        val edge = sharp.edges.single { it.midpoint.z == height && it.curve is Circle }
        val recut = Blends.fillet(sharp, listOf(edge), back, "rim").orThrow()
        assertNull(TurnedSections.matched(file, recut, fit.linear).getValue(picked))
        val made = checkNotNull(sharp.restoreFittedRounds(file, chain, fit))
        assertTrue(TurnedSections.matched(file, made, fit.linear).all { it.key == it.value })
        assertTrue(TurnedSections.matched(made, file, fit.linear).all { it.key == it.value })
        assertEquals(emptyList(), BodyCheck.findings(made))
    }

    @Test
    fun theOriginalTrimsCannotReplaceAnEditedSupport() {
        val changed = cylinder(radius + back, height)
        assertNull(changed.restoreFittedRounds(file, chain, fit))
    }

    @Test
    fun sewingThePatchKeepsUnrelatedChanges() {
        val counts = listOf(10, 1000).map { n ->
            val others = (1..n).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius + it * back), "box$it").faces }
            val edited = Body(sharp.faces + others)
            val before = fittedNeighbours.count
            val made = checkNotNull(edited.restoreFittedRounds(file, chain, fit))
            assertEquals(file.faces.size + others.size, made.faces.size)
            assertTrue(made.faceCalled(others.last().name) === others.last())
            fittedNeighbours.count - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
