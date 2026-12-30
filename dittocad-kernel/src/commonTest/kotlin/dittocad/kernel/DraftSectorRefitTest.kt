package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RevolutionRoles
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.draftToolName
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftSectorRefitTest {
    private val corner = Vec2(-2.0, 0.3)
    private val path = ProfileLoop.Path(
        corner,
        listOf(
            Segment.LineTo(Vec2(0.0, 0.3)),
            Segment.ArcTo(Vec2(0.3, 0.0), Vec2(0.0, 0.0), counterclockwise = false),
            Segment.LineTo(Vec2(0.3, -2.0)),
            Segment.LineTo(Vec2(3.0, -2.0)),
            Segment.LineTo(Vec2(3.0, 3.0)),
            Segment.LineTo(Vec2(-2.0, 3.0)),
            Segment.LineTo(corner),
        ),
    )
    private val stock = Solids.extrude(Profile(path), Frame.WORLD, 2.4, "slot").orThrow()
    private val end = stock.faces.single { it.surface is Cylinder }
    private val pick = setOf(end.name)
    private val angle = PI / 60
    private val fit = Tolerance.DEFAULT
    private val first = full(angle)
    private val second = full(angle * 1.01)

    private fun full(value: Double) = Shells.draft(stock, pick, value, Frame.WORLD).orThrow()

    @Test
    fun bothRadialFacesMustHaveTheSameOriginsOnTheNextDraft() {
        val refit = assertNotNull(FaceRefit.draft(stock, first, pick, angle, Frame.WORLD))
        assertTrue(refit.agrees(angle * 1.01, second))
        for (role in listOf(RevolutionRoles.START, RevolutionRoles.END)) {
            val name = FaceName(draftToolName(end) + "." + role)
            val cap = assertNotNull(second.faceCalled(name))
            val origins = cap.origins + FaceName("other")
            val replaced = Face(cap.surface, cap.forward, cap.loops, cap.name, origins)
            val wrong = carriedBody(second, mapOf(cap to listOf(replaced)), emptyList())
            assertFalse(refit.agrees(angle * 1.01, wrong))
        }
        assertNull(refit.at(angle / 2))
    }

    private fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, Booleans.runs)

    @Test
    fun theConeMeetsTheTwoFixedEndsWithoutRepeatingTheCut() {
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
            val draft = assertNotNull(FaceRefit.draft(from, made, pick, angle, Frame.WORLD))
            assertTrue(draft.agrees(angle * 1.01, proof))
            val preview = assertNotNull(draft.at(next))
            val delta = work().zip(start, Long::minus)
            assertTrue(delta.first() > 0L)
            assertEquals(0L, delta.last())
            assertSame(other.last(), preview.faceCalled(other.last().name))
            assertTrue(BodyCheck.newFindings(preview, listOf(made), fit).isEmpty())
            assertEquals(expected.properties.volume, preview.properties.volume, fit.linear)
            assertEquals(expected.faces.map { it.name to it.origins }, preview.faces.map { it.name to it.origins })
            delta
        }
        assertEquals(counts.first(), counts.last())
    }
}
