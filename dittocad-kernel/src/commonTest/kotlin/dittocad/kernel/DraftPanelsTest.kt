package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.DraftMove
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftPanelsTest {
    private val fit = Tolerance.DEFAULT
    private val names = setOf(FaceName("sector.side1"))
    private val pick = names.single()
    private val angle = PI / 60
    private val second = angle * 1.01
    private val third = angle * 1.02

    private fun stock(): Body {
        val scale = 0.02
        val rise = 0.125
        fun point(x: Double, y: Double) = Vec2(x * scale, y * scale)
        fun bend(a: Vec2, control: Vec2, b: Vec2): Segment {
            val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
            val points = listOf(a, control, b).map { Vec3(it.x, it.y, 0.0) }
            return Segment.CurveTo(b, BSplineCurve(2, knots, points))
        }
        val start = point(-2.0, rise)
        val left = point(-1.0, 0.0)
        val right = point(1.0, 0.0)
        val end = point(2.0, rise)
        val outline = ProfileLoop.Path(
            start,
            listOf(
                bend(start, point(-1.5, rise), left),
                bend(left, point(0.0, -0.25), right),
                bend(right, point(1.5, rise), end),
                Segment.LineTo(point(2.0, 2.0)),
                Segment.LineTo(point(-2.0, 2.0)),
                Segment.LineTo(start),
            ),
        )
        return Solids.extrude(Profile(outline), Frame.WORLD, scale / 2, "sector").orThrow()
    }

    private fun full(body: Body, value: Double) = Shells.draft(body, names, value, Frame.WORLD, fit).orThrow()

    private fun Body.wall() = assertNotNull(faceCalled(pick))

    private fun panels(stock: Body, made: Body): List<Face> {
        val wall = made.wall()
        val neutral = stock.wall().edges.single { edge ->
            stock.facesOn(edge).any { it.name == FaceName("sector.bottom") }
        }
        assertIs<BSplineCurve>(neutral.curve)
        assertSame(neutral, wall.edges.single { it in stock.wall().edges })
        assertIs<BSplineSurface>(wall.surface)
        assertEquals(4, wall.edges.size)
        val sides = made.facesBeside(wall).filter { stock.faceCalled(it.name) == null }
        assertEquals(2, sides.size)
        val end = made.facesBeside(wall).single { it.name == FaceName("sector.top") }
        assertIs<Plane>(end.surface)
        assertEquals(stock.faces.size + sides.size, made.faces.size)
        for (panel in sides) {
            assertIs<Plane>(panel.surface)
            assertEquals(3, panel.edges.size)
            assertIs<Line>(panel.edges.single { it in stock.wall().edges }.curve)
            assertIs<Line>(panel.edges.single { it in end.edges }.curve)
            assertIs<BSplineCurve>(panel.edges.single { it in wall.edges }.curve)
        }
        return sides
    }

    private fun sameDraft(stock: Body, full: Body, preview: Body) {
        assertTrue(BodyCheck.findings(preview).isEmpty())
        assertEquals(full.faces.map { it.name to it.origins }, preview.faces.map { it.name to it.origins })
        val target = DraftMove(names, third, Frame.WORLD, fit).surfaceOf(stock.wall())
        assertEquals(target, preview.wall().surface)
        val current = panels(stock, preview)
        val expected = panels(stock, full)
        assertEquals(expected.map { it.name }.toSet(), current.map { it.name }.toSet())
        for (face in current + preview.wall()) {
            val other = assertNotNull(full.faceCalled(face.name))
            assertEquals(other.forward, face.forward)
            for (edge in face.edges) {
                val across = preview.facesOn(edge).single { it !== face }.name
                val match = other.edges.single { full.facesOn(it).any { next -> next.name == across } }
                assertTrue(edge.midpoint.distanceTo(match.midpoint) <= fit.linear)
                assertTrue(edge.startVertex.position.distanceTo(match.startVertex.position) <= fit.linear)
                assertTrue(edge.endVertex.position.distanceTo(match.endVertex.position) <= fit.linear)
            }
        }
        assertTrue(abs(MassProperties.taken(full, preview, stock.bounds)) <= fit.linear * full.properties.area)
    }

    @Test
    fun aSplineWallKeepsItsNeutralEdgeAndBothPanelsAsTheDraftGrows() {
        val stock = stock()
        val first = full(stock, angle)
        val next = full(stock, second)
        val last = full(stock, third)
        val recipe = assertNotNull(FaceRefit.draft(stock, first, names, angle, Frame.WORLD, fit))
        assertTrue(recipe.agrees(second, next))
        assertFalse(recipe.agrees(second, first))
        assertSame(stock, recipe.at(0.0))
        assertSame(first, recipe.at(angle))
        val preview = assertNotNull(recipe.at(third))
        sameDraft(stock, last, preview)
        fun widths(body: Body): Map<FaceName, Double> {
            val end = assertNotNull(body.faceCalled(FaceName("sector.top")))
            return panels(stock, body).associate { side ->
                val rail = side.edges.single { it in end.edges }
                side.name to rail.startVertex.position.distanceTo(rail.endVertex.position)
            }
        }
        val from = widths(first)
        val middle = widths(next)
        val to = widths(preview)
        for ((side, width) in middle) assertTrue(from.getValue(side) < width && width < to.getValue(side))
    }

    @Test
    fun equalAreaPanelsOnOppositeSidesCannotTradeNamesInTheSecondDraft() {
        val stock = stock()
        val first = full(stock, angle)
        val next = full(stock, second)
        val recipe = assertNotNull(FaceRefit.draft(stock, first, names, angle, Frame.WORLD, fit))
        val sides = panels(stock, next)
        val swapped = sides.zip(sides.reversed()).associate { (side, opposite) ->
            side to listOf(Face(side.surface, side.forward, side.loops, opposite.name, opposite.origins))
        }
        val mismatch = carriedBody(next, swapped, emptyList())
        assertTrue(BodyCheck.findings(mismatch).isEmpty())
        assertFalse(recipe.agrees(second, mismatch))
        assertTrue(recipe.agrees(second, next))
    }

    @Test
    fun thePanelProofAndNextStepReadNoOtherSolids() {
        fun work() = listOf(
            MoveWork.surfacesRead,
            MoveWork.edgesRead,
            FaceReads.faces,
            MeasureWork.borrowed,
            Booleans.runs,
            TracingWork.cells,
        )
        fun counted(count: Int): List<Long> {
            val far = (1..count).flatMap { index ->
                val at = Frame(Vec3.X * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$index", at).orThrow().faces
            }
            val other = Body(far)
            fun together(local: Body) = carriedBody(other, emptyMap(), local.faces)
            val sector = stock()
            val stock = together(sector)
            val first = together(full(sector, angle))
            val next = together(full(sector, second))
            val before = work()
            val recipe = assertNotNull(FaceRefit.draft(stock, first, names, angle, Frame.WORLD, fit))
            assertTrue(recipe.agrees(second, next))
            val preview = assertNotNull(recipe.at(third))
            val delta = work().zip(before) { now, was -> now - was }
            assertSame(far.last(), preview.faceCalled(far.last().name))
            assertTrue(delta.first() > 0L)
            assertTrue(delta[3] > 0L)
            assertEquals(listOf(0L, 0L), delta.takeLast(2))
            return delta
        }
        assertEquals(counted(10), counted(1_000))
    }
}
