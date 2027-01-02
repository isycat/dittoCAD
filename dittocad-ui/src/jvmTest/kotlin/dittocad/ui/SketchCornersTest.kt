package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchPointId
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SketchCornersTest {
    private val session = Session(Part(), "bracket")
    private val workspace = Workspace(session)
    private val feature = FeatureId("F1")

    // At four pixels per millimetre the rectangle's corners land on whole pixels.
    private val camera = Camera(Vec3.ZERO, 75.0, -PI / 2, PI / 2, fieldOfView = PI / 2)
    private val mode = session.view.sketch
    private val sketch get() = checkNotNull(sketchOf(session, feature))
    private val solved get() = session.evaluation.sketches.getValue(feature)

    private fun pointer() = SketchPointer(session, feature, camera, 800 to 600, reach = 8f)

    private fun pixel(x: Double, y: Double) = camera.project(Vec3(x, y, 0.0), 800, 600)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun click(x: Double, y: Double) = pointer().click(pixel(x, y), adding = false)

    private fun open(pick: () -> List<SketchItem> = { emptyList() }): SketchCorners {
        session.newSketch()
        workspace.runKeys("R")
        click(0.0, 0.0)
        click(30.0, 20.0)
        mode.picked = pick()
        assertTrue(workspace.runKeys("Shift+T"))
        return assertNotNull(mode.corners)
    }

    @Test
    fun pointsAndPairsPreviewTogetherAndApplyInOneEdit() {
        val corners = open()
        val before = sketch
        click(30.0, 20.0)
        click(0.0, 20.0)
        click(15.0, 0.0)
        pointer().hover(pixel(30.0, 10.0))
        assertNotNull(corners.proposed)
        click(30.0, 10.0)
        assertEquals(3, corners.cuts.size)
        assertNull(corners.first)
        corners.size("4 mm")
        val small = corners.cuts
        corners.size("12 mm")
        assertFalse(corners.applies)
        assertEquals(small, corners.cuts)
        assertEquals(before, sketch)
        corners.size("3 mm")
        assertTrue(workspace.runKeys("Enter"))
        assertNull(mode.corners)
        val arcs = sketch.curves.filterIsInstance<SketchCurve.Arc>()
        assertEquals(3, arcs.size)
        arcs.forEach { assertEquals(3.0, solved.geometry.radii.getValue(it.id), 1e-9) }
        assertEquals(6, sketch.constraints.filterIsInstance<SketchConstraint.Tangent>().size)
        assertTrue(solved.conflicting.isEmpty())
        val after = sketch
        session.undo()
        assertEquals(before, sketch)
        session.redo()
        assertEquals(after, sketch)
        val reopened = Session(DocumentFormat.decode(DocumentFormat.encode(session.document)), "reopened")
        assertEquals(after, sketchOf(reopened, feature))
    }

    @Test
    fun previewShowsOneSizeAndBothContactsOfEachRound() {
        val corners = open()
        click(30.0, 20.0)
        click(0.0, 20.0)
        corners.size("4 mm")
        val radius = liveSizes(mode).single()
        assertTrue(radius.radius)
        assertTrue(radius.from.distanceTo(Vec2(26.0, 16.0)) < 1e-9)
        assertEquals(4.0, radius.from.distanceTo(radius.to), 1e-9)
        assertTrue(radius.to.x > radius.from.x && radius.to.y > radius.from.y)
        assertEquals(1, drawingSizes(session).size)
        val contacts = corners.cuts.tangentContacts()
        assertEquals(4, contacts.size)
        assertTrue(contacts.any { it.distanceTo(Vec2(26.0, 20.0)) < 1e-9 })
        assertTrue(contacts.any { it.distanceTo(Vec2(30.0, 16.0)) < 1e-9 })
        corners.size("16 mm")
        assertEquals(radius, liveSizes(mode).single())
        corners.remove(corners.selected.first())
        corners.size("3 mm")
        assertEquals(2, corners.cuts.tangentContacts().size)
        assertTrue(liveSizes(mode).single().to.x < liveSizes(mode).single().from.x)
        corners.shape(SketchTool.CHAMFER)
        assertTrue(corners.cuts.tangentContacts().isEmpty())
        val distance = liveSizes(mode).single()
        assertFalse(distance.radius)
        assertEquals(3.0, distance.from.distanceTo(distance.to), 1e-9)
        corners.remove()
        assertTrue(liveSizes(mode).isEmpty())
    }

    @Test
    fun mixedPreselectionCountsEachOnceAndDroppingOneLeavesItsPointJoined() {
        val corners = open {
            sketch.curves.map { SketchItem.Curve(it.id) } + SketchItem.Point(sketch.points.first().id)
        }
        assertEquals(4, corners.cuts.size)
        val sharp = corners.selected.first()
        corners.remove(sharp)
        corners.shape(SketchTool.CHAMFER)
        assertEquals(3, corners.cuts.size)
        session.applyTool()
        assertEquals(sharp.pair, sketch.linesAt.getValue(checkNotNull(sharp.shared)).map { it.id }.toSet())
        assertEquals(3, sketch.constraints.filterIsInstance<SketchConstraint.Distance>().size)
        assertTrue(sketch.curves.none { it is SketchCurve.Arc })
        assertTrue(solved.conflicting.isEmpty())
    }

    @Test
    fun parallelKeepsTheFirstLineAndAClickOnItLetsGo() {
        val corners = open { listOf(SketchItem.Curve(sketch.curves.first().id)) }
        val first = assertNotNull(corners.first)
        click(15.0, 20.0)
        assertEquals(Language.spoken.linesDoNotMeet(), corners.warning)
        assertEquals(first, corners.first)
        click(15.0, 0.0)
        assertNull(corners.first)
        click(30.0, 20.0)
        click(30.0, 20.0)
        assertTrue(corners.cuts.isEmpty())
        click(30.0, 20.0)
        val middle = corners.cuts.single().run.let { it[it.size / 2] }
        click(middle.x, middle.y)
        assertTrue(corners.cuts.isEmpty())
        click(30.0, 0.0)
        session.cancelTool()
        assertNull(mode.corners)
        assertEquals(4, sketch.curves.size)
    }

    @Test
    fun pickingCrossingLinesBeforeOpeningKeepsTheSidesClicked() {
        session.newSketch()
        session.editSketch(feature) { definition ->
            val across = definition.withLine(Placed.Free(Vec2(-20.0, 0.0)), Placed.Free(Vec2(20.0, 0.0))).first
            across.withLine(Placed.Free(Vec2(0.0, -20.0)), Placed.Free(Vec2(0.0, 20.0))).first
        }
        mode.use(SketchTool.SELECT)
        pointer().click(pixel(-12.0, 0.0), adding = false)
        pointer().click(pixel(0.0, 12.0), adding = true)
        assertTrue(workspace.runKeys("Shift+T"))
        val corners = assertNotNull(mode.corners)
        corners.size("3 mm")
        val centre = checkNotNull(corners.cuts.single().centre)
        assertTrue(centre.distanceTo(Vec2(-3.0, 3.0)) < 1e-9)
        session.applyTool()
        val arc = sketch.curves.filterIsInstance<SketchCurve.Arc>().single()
        assertTrue(solved.geometry.points.getValue(arc.centre).distanceTo(centre) < 1e-9)
    }

    @Test
    fun crossingKeepsEachClickedHalfAndAGapExtendsBothEnds() {
        fun line(name: String, from: Vec2, to: Vec2, click: Vec2) = CornerLine(
            SketchCurve.Line(SketchCurveId(name), SketchPointId(name + "a"), SketchPointId(name + "b")),
            from,
            to,
            click,
        )
        val left = Vec2(-10.0, 0.0)
        val up = Vec2(0.0, 10.0)
        val across = line("x", left, Vec2(10.0, 0.0), left)
        val vertical = line("y", up, Vec2(0.0, -10.0), up)
        val crossing = checkNotNull(across.meeting(vertical))
        val round = checkNotNull(crossing.cut(SketchTool.FILLET, 2.0))
        assertTrue(checkNotNull(round.centre).distanceTo(Vec2(-2.0, 2.0)) < 1e-9)
        val short = line("x", left, Vec2(-5.0, 0.0), left)
        val high = line("y", up, Vec2(0.0, 5.0), up)
        val gap = checkNotNull(short.meeting(high))
        val chamfer = checkNotNull(gap.cut(SketchTool.CHAMFER, 2.0))
        assertEquals(Vec2(-2.0, 0.0), chamfer.a)
        assertEquals(Vec2(0.0, 2.0), chamfer.b)
    }

    @Test
    fun aCornerLookupDoesNotVisitUnrelatedLinesAfterIndexing() {
        open()
        val original = sketch
        val point = original.points.first().id
        listOf(10, 1000).forEach { count ->
            var reads = 0
            val lines = object : AbstractList<SketchCurve>() {
                override val size = original.curves.size + count

                override fun get(index: Int): SketchCurve {
                    reads++
                    return original.curves.getOrNull(index) ?: SketchCurve.Line(
                        SketchCurveId("extra$index"),
                        SketchPointId("left$index"),
                        SketchPointId("right$index"),
                    )
                }
            }
            val indexed = original.copy(curves = lines)
            assertNotNull(FilletCorner.at(indexed, solved, point))
            assertTrue(reads >= count)
            reads = 0
            val corner = assertNotNull(FilletCorner.at(indexed, solved, point))
            val cut = assertNotNull(corner.cut(SketchTool.FILLET, 2.0))
            assertEquals(2, listOf(cut).tangentContacts().size)
            assertEquals(0, reads)
        }
    }
}
