package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.DraftMove
import dittocad.kernel.construct.DraftPivot
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.PlaneDraftDepths
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.calledAsBefore
import dittocad.kernel.construct.draftToolName
import dittocad.kernel.construct.halfSpaceBox
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftCylinderCutTest {
    private val corner = Vec2(-2.0, 1.0)
    private val path = ProfileLoop.Path(
        corner,
        listOf(
            Segment.LineTo(Vec2(0.0, 1.0)),
            Segment.ArcTo(Vec2(1.0, 0.0), Vec2(0.0, 0.0), counterclockwise = false),
            Segment.LineTo(Vec2(1.0, -2.0)),
            Segment.LineTo(Vec2(-2.0, -2.0)),
            Segment.LineTo(corner),
        ),
    )
    private val blank = Solids.extrude(Profile(path), Frame.WORLD, 12.0, "bar").orThrow()
    private val across = Frame(Vec3(-5.0, 0.0, 0.0), Vec3.Y, Vec3.Z)
    private val section = Profile.polygon(listOf(Vec2(-3.0, 1.5), Vec2(2.0, 4.0), Vec2(2.0, 8.0), Vec2(-3.0, 10.5)))
    private val stock = Booleans.intersect(blank, Solids.extrude(section, across, 10.0, "ends").orThrow()).orThrow()
    private val round = stock.faces.single { it.surface is Cylinder }
    private val pick = setOf(round.name)
    private val neutral = Frame.fromZ(Vec3.Y, Vec3.Y)
    private val angle = PI / 60
    private val fit = Tolerance.DEFAULT
    private val first = full(angle)
    private val second = full(angle * 1.01)

    // The two sloping ends leave the planar ends of the cutting cylinder inside the bar.
    private fun full(value: Double): Body {
        val move = DraftMove(pick, value, neutral, fit)
        val plane = move.surfaceOf(round) as Plane
        val tool = PlaneDraftDepths(round, plane, true, fit)
        val slab = checkNotNull(tool.inwardCylinder())
        val bounds = slab.bounds to stock.bounds.size.length
        val half = checkNotNull(halfSpaceBox(plane, true, bounds, draftToolName(round), fit))
        val piece = Booleans.intersect(slab, half).orThrow()
        return Booleans.subtract(stock, piece).orThrow().calledAsBefore(stock, round, plane, fit)
    }

    @Test
    fun onlyTheSameToolCanMoveTheCutWall() {
        val refit = assertNotNull(FaceRefit.draft(stock, first, pick, angle, neutral))
        assertTrue(refit.agrees(angle * 1.01, second))
        val wall = second.faces.single { it.surface is Cylinder }
        val origins = wall.origins + FaceName("other")
        val replaced = Face(wall.surface, wall.forward, wall.loops, wall.name, origins)
        val wrong = carriedBody(second, mapOf(wall to listOf(replaced)), emptyList())
        assertFalse(refit.agrees(angle * 1.01, wrong))
        assertNull(refit.at(angle / 2))
    }

    @Test
    fun onlyTheLineEndingAtTheFixedCornerCanStayAgainstTheDraft() {
        val refit = assertNotNull(FaceRefit.draft(stock, first, pick, angle, neutral))
        assertTrue(refit.agrees(angle * 1.01, second))
        val preview = assertNotNull(refit.at(angle * 1.02))
        val was = assertNotNull(first.faceCalled(round.name))
        val now = assertNotNull(preview.faceCalled(round.name))
        val pivot = DraftPivot(was, now, preview, fit)
        val hinge = was.edges.single { abs(Plane(neutral).signedDistance(it.midpoint)) <= fit.linear }
        val flat = first.facesOn(hinge).single { it !== was }
        val corner = hinge.startVertex
        val across = flat.edges.single { it !== hinge && (it.startVertex === corner || it.endVertex === corner) }
        assertTrue(pivot.misses(flat, across))
        assertFalse(pivot.misses(flat, hinge))
        val ends = listOf(hinge.startVertex, hinge.endVertex)
        val far = flat.edges.first { it.startVertex !in ends && it.endVertex !in ends }
        assertFalse(pivot.misses(flat, far))
    }

    private fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, Booleans.runs)

    @Test
    fun theDraftChangesTheRadiusWithoutRepeatingTheCut() {
        val next = angle * 1.02
        val before = Booleans.runs
        val third = full(next)
        assertTrue(Booleans.runs > before)
        val counts = listOf(10, 1_000).map { count ->
            val other = (1..count).flatMap { i ->
                val origin = Frame(Vec3(10.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$i", origin).orThrow().faces
            }
            val from = Body(stock.faces + other)
            fun whole(body: Body) = carriedBody(from, stock.faces.associateWith { emptyList() }, body.faces)
            val made = whole(first)
            val proof = whole(second)
            val expected = whole(third)
            val start = work()
            val draft = assertNotNull(FaceRefit.draft(from, made, pick, angle, neutral))
            assertTrue(draft.agrees(angle * 1.01, proof))
            val preview = assertNotNull(draft.at(next))
            val delta = work().zip(start, Long::minus)
            assertTrue(delta.first() > 0L)
            assertEquals(0L, delta.last())
            assertSame(other.last(), preview.faceCalled(other.last().name))
            assertTrue(BodyCheck.newFindings(preview, listOf(made), fit).isEmpty())
            val wall = third.faces.single { it.surface is Cylinder }
            assertEquals(wall.surface, preview.faceCalled(wall.name)?.surface)
            assertNotEquals(wall.surface, first.faceCalled(wall.name)?.surface)
            assertEquals(expected.properties.volume, preview.properties.volume, fit.linear)
            assertEquals(expected.faces.map { it.name to it.origins }, preview.faces.map { it.name to it.origins })
            delta
        }
        assertEquals(counts.first(), counts.last())
    }
}
