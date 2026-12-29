package dittocad.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import dittocad.drawing.SheetLayout
import dittocad.exchange.sheet.SheetMark
import dittocad.kernel.math.Vec2
import dittocad.model.document.DimensionKind
import dittocad.model.document.DrawingId
import dittocad.model.document.EdgeAnchor
import dittocad.model.document.EdgePoint
import dittocad.model.document.ViewId
import dittocad.model.document.ViewKind
import dittocad.model.document.ViewSide
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A drawing is part of its document, opened in a tab of its own, made again from the part, and edited and undone with it. */
@OptIn(ExperimentalTestApi::class)
class DrawingTabTest {
    /** Files written, by form, as text. */
    private class Written : DocumentFiles {
        val forms = mutableListOf<FileForm>()
        val texts = mutableListOf<String>()

        override suspend fun pick(): OpenedFile? = null

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile {
            forms += form
            texts += bytes.decodeToString()
            return SavedFile(name, "$name.${form.extension}")
        }
    }

    private val files = Written()
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(session, documentFiles = files)

    private fun newDrawing(): DrawingId {
        assertTrue(workspace.runCommand(DrawingCommands.NEW_DRAWING))
        return session.document.drawings.last().id
    }

    @Test
    fun aDrawingTabKeepsItsFramingAndPickingWhileBehindAnotherTab() {
        val tab = Tab.Drawing(session, newDrawing())
        val editor = workspace.drawingEditors.of(tab)
        editor.framing.zoom = 2f
        editor.measure(true)
        workspace.show(Tab.Part(session))
        workspace.show(tab)
        assertEquals(2f, workspace.drawingEditors.of(tab).framing.zoom, "the zoom it was left at")
        assertTrue(workspace.drawingEditors.of(tab).measuring, "still picking dimensions")
        workspace.close(tab)
        assertEquals(1f, workspace.drawingEditors.of(tab).framing.zoom, "closed, it opens fitted again")
    }

    @Test
    fun aNewDrawingHasTheStandardViewsAndOpensInItsTab() {
        val id = newDrawing()
        assertEquals(Tab.Drawing(session, id), workspace.shown)
        val made = assertNotNull(session.drawn(id))
        assertEquals(4, made.drawn.views.size, "front, above, side and isometric")
        assertEquals(emptyList(), made.drawn.problems)
        assertTrue(made.picture.marks.isNotEmpty())
        // Undone from the drawing's tab, the drawing is undone in its document.
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertTrue(session.document.drawings.isEmpty())
    }

    @Test
    fun aDrawingIsMadeOnlyWhileItsTabIsOpen() {
        val id = newDrawing()
        workspace.close(workspace.shown)
        session.changeDrawing(id) { it.copy(scale = "1:2") }
        assertNull(session.drawn(id))
        workspace.openDrawing(session, id)
        assertEquals("1:2", session.drawn(id)?.drawn?.drawing?.scale)
    }

    @Test
    fun closingAPartClosesItsDrawings() {
        newDrawing()
        workspace.close(Tab.Part(session))
        assertTrue(workspace.tabs.none { it is Tab.Drawing })
    }

    @Test
    fun aViewCarriedTakesTheViewsMadeFromItAsOneEdit() {
        val id = newDrawing()
        val editor = DrawingEditor(session, id).apply { drawn = session.drawn(id)?.drawn }
        val front = session.document.drawing(id).views.first()
        val before = session.document.drawing(id).views.associate { it.id to it.at }
        assertTrue(editor.grab(Vec2(front.at.x, front.at.y)))
        editor.carry(Vec2(5.0, 0.0))
        editor.carry(Vec2(5.0, -2.0))
        editor.release()
        val moved = session.document.drawing(id).views
        val made = session.document.drawing(id).madeFrom(front.id)
        moved.filter { it.id in made }.forEach { assertEquals(before.getValue(it.id).x + 10.0, it.at.x, 1e-9) }
        assertTrue(session.canUndo)
        session.undo()
        assertEquals(before, session.document.drawing(id).views.associate { it.id to it.at })
    }

    @Test
    fun twoPointsClickedMakeADistanceThatMeasuresThePart() {
        val id = newDrawing()
        val editor = DrawingEditor(session, id).apply { drawn = session.drawn(id)?.drawn }
        val front = assertNotNull(editor.drawn).views.first()
        val corners = front.shown.picks.corners.filter { it.anchor.point != EdgePoint.MIDDLE }.map { front.onSheet(it.at) }
            .distinctBy { it.x.toInt() to it.y.toInt() }
        editor.measure(true)
        editor.click(corners[0])
        editor.click(corners.drop(1).first { it.distanceTo(corners[0]) > 2 * REACH_MM })
        val dimension = session.document.drawing(id).dimensions.single()
        assertTrue(dimension.kind is DimensionKind.Distance)
        assertTrue(assertNotNull(session.drawn(id)).drawn.dimensions.single().value > 0.0)
    }

    @Test
    fun anEdgeClickedAtItsMiddleGivesItsLengthAndTheMiddleIsASecondPoint() {
        val id = newDrawing()
        val editor = DrawingEditor(session, id).apply { drawn = session.drawn(id)?.drawn }
        val front = assertNotNull(editor.drawn).views.first()
        val straight = front.shown.picks.straights.maxBy { it.from.distanceTo(it.to) }
        val middle = front.onSheet((straight.from + straight.to) * 0.5)
        editor.measure(true)
        editor.click(middle)
        assertNull(editor.pending, "no distance started")
        val length = session.document.drawing(id).dimensions.single().kind as DimensionKind.Distance
        assertEquals(listOf(EdgePoint.FIRST, EdgePoint.LAST), listOf(length.from.point, length.to.point), "the edge's length")
        val end = front.shown.picks.corners.first {
            it.anchor.point != EdgePoint.MIDDLE &&
                front.onSheet(it.at).distanceTo(middle) > 2 * REACH_MM
        }
        editor.click(front.onSheet(end.at))
        assertNotNull(editor.pending, "a corner starts a distance")
        editor.click(middle)
        val distance = session.document.drawing(id).dimensions.last().kind as DimensionKind.Distance
        assertEquals(EdgePoint.MIDDLE, distance.to.point, "the middle as its second point")
    }

    @Test
    fun aDimensionsValueIsCarriedWhereItIsDraggedAsOneEdit() {
        val id = newDrawing()
        val front = session.document.drawing(id).views.first()
        val made = assertNotNull(session.drawn(id)).drawn.views.first()
        val edge = made.shown.picks.straights.first().edge
        session.addDimension(id, front.id, DimensionKind.Distance(EdgeAnchor(edge, EdgePoint.FIRST), EdgeAnchor(edge, EdgePoint.LAST)))
        val editor = DrawingEditor(session, id).apply { drawn = session.drawn(id)?.drawn }
        val drawn = assertNotNull(editor.drawn).dimensions.single()
        val from = SheetLayout.valueAt(drawn)
        assertTrue(editor.grab(from))
        editor.carry(Vec2(4.0, 6.0))
        editor.carry(Vec2(2.0, 3.0))
        editor.release()
        val moved = assertNotNull(session.drawn(id)).drawn.dimensions.single()
        assertTrue((SheetLayout.valueAt(moved) - (from + Vec2(6.0, 9.0))).length < 1e-6)
        assertEquals(front.at, session.document.drawing(id).views.first().at, "the view stayed where it was")
        session.undo()
        assertEquals(drawn.dimension, session.document.drawing(id).dimensions.single())
    }

    @Test
    fun aCuttingLineAndADetailsCircleAreDraggedWhereTheyMark() {
        val id = newDrawing()
        val front = session.document.drawing(id).views.first()
        val editor = DrawingEditor(session, id).apply { drawn = session.drawn(id)?.drawn }
        editor.addFrom(front.id, sectionOf(session.document.drawing(id), front.id))
        editor.addFrom(front.id, detailOf(session.document.drawing(id), front.id, Vec2(0.0, 0.0)))
        val (section, detail) = session.document.drawing(id).views.takeLast(2)
        fun made(view: ViewId) = assertNotNull(session.drawn(id)).drawn.views.single { it.view.id == view }
        val parent = made(front.id)
        val cutAt = { made(section.id).cut!!.point dot parent.frame.right }
        val before = cutAt()

        // The cutting line, grabbed off the view's middle, moved 5 mm of paper to the right: the cut moves with it.
        editor.drawn = session.drawn(id)?.drawn
        assertTrue(editor.grab(parent.onSheet(made(section.id).cut!!.point) + Vec2(0.0, 2.0)))
        editor.carry(Vec2(3.0, 1.0))
        editor.carry(Vec2(2.0, -1.0))
        editor.release()
        assertEquals(before + 5.0 / parent.scale, cutAt(), 1e-9)
        assertEquals(section.id, editor.selected)

        // The detail's circle, grabbed on its rim, carried 3 right and 4 up: it looks there.
        editor.drawn = session.drawn(id)?.drawn
        val radius = assertNotNull(made(detail.id).clip) * parent.scale
        assertTrue(editor.grab(parent.onSheet(Vec2(0.0, 0.0)) + Vec2(0.0, radius)))
        editor.carry(Vec2(3.0, 4.0))
        editor.release()
        val centre = (session.document.drawing(id).view(detail.id).kind as ViewKind.Detail).centre
        assertEquals(3.0 / parent.scale, centre.x, 1e-9)
        assertEquals(4.0 / parent.scale, centre.y, 1e-9)

        // Each drag one edit.
        session.undo()
        assertEquals(detail.kind, session.document.drawing(id).view(detail.id).kind)
        session.undo()
        assertEquals(section.kind, session.document.drawing(id).view(section.id).kind)
    }

    @Test
    fun aViewFromASideStandsBesideItsView() {
        val id = newDrawing()
        val editor = DrawingEditor(session, id).apply { drawn = session.drawn(id)?.drawn }
        val front = session.document.drawing(id).views.first()
        editor.addFrom(front.id, ViewKind.Projected(front.id, ViewSide.BELOW))
        val added = session.document.drawing(id).views.last()
        assertEquals(ViewKind.Projected(front.id, ViewSide.BELOW), added.kind)
        assertEquals(added.id, editor.selected)
        assertTrue(assertNotNull(session.drawn(id)).drawn.views.any { it.view.id == added.id })
    }

    @Test
    fun theDrawingsTabShowsItsSheetAndExportsPdfDxfAndSvg() = uiTest {
        setContent { DittoScreen(workspace) }
        newDrawing()
        waitForIdle()
        onNode(hasTestTag(DRAWING_SHEET)).assertExists()
        onNode(hasTestTag(DRAWING_PANEL)).assertExists()
        assertTrue(workspace.runCommand(DrawingCommands.EXPORT_PDF))
        settleUntil("the first file written") { files.texts.size == 1 }
        assertTrue(workspace.runCommand(DrawingCommands.EXPORT_DXF))
        settleUntil("the second file written") { files.texts.size == 2 }
        assertTrue(workspace.runCommand(DrawingCommands.EXPORT_SVG))
        settleUntil("the third file written") { files.texts.size == 3 }
        assertEquals(listOf(FileForm.PDF, FileForm.DXF, FileForm.SVG), files.forms)
        assertTrue(files.texts[0].startsWith("%PDF"))
        assertTrue("ENTITIES" in files.texts[1])
        assertTrue(files.texts[2].startsWith("<?xml") && "<svg" in files.texts[2])
    }

    @Test
    fun theTitleBlockIsWrittenInTheDrawingPanelAsOneEdit() = uiTest {
        setContent { DittoScreen(workspace) }
        val id = newDrawing()
        waitForIdle()
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("$TITLE_FIELD:Number"))).performTextReplacement("WB-0042")
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("$TITLE_FIELD:Number"))).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("WB-0042", session.document.drawing(id).titleBlock.number)
        settleUntil("the title block read back") { session.drawn(id)?.drawn?.drawing?.titleBlock?.number == "WB-0042" }
        assertTrue(assertNotNull(session.drawn(id)).picture.marks.any { it is SheetMark.Text && it.text == "WB-0042" }, "on the sheet")
        session.undo()
        assertEquals("", session.document.drawing(id).titleBlock.number, "one undo takes it back")
    }

    /** The drawing's tab drawn off-screen, as the window shows it, to build/drawings/drawing-tab.png to look at. */
    @Test
    fun theDrawingsTabDrawsItsSheetAndPanels() {
        val id = newDrawing()
        session.addDimension(id, session.document.drawing(id).views.first().id, aDistance(id))
        val scene = ImageComposeScene(TAB_WIDTH, TAB_HEIGHT, Density(1f)) { DittoScreen(workspace) }
        try {
            scene.render()
            val image = scene.render(SETTLE_NANOS)
            val file = java.io.File("build/drawings/drawing-tab.png")
            file.parentFile.mkdirs()
            file.writeBytes(assertNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
            // The paper is drawn between the panels: white where nothing is marked, below the views.
            val pixels = Bitmap.makeFromImage(image)
            assertEquals(WHITE, pixels.getColor(TAB_WIDTH / 2, TAB_HEIGHT * 2 / 3))
        } finally {
            scene.close()
        }
    }

    /** A distance across the first straight edge of drawing [id]'s first view. */
    private fun aDistance(id: DrawingId): DimensionKind {
        val edge = assertNotNull(session.drawn(id)).drawn.views.first().shown.picks.straights.first().edge
        return DimensionKind.Distance(EdgeAnchor(edge, EdgePoint.FIRST), EdgeAnchor(edge, EdgePoint.LAST))
    }

    private companion object {
        const val TAB_WIDTH = 1440
        const val TAB_HEIGHT = 900
        const val SETTLE_NANOS = 100_000_000L
        const val WHITE = -1

        // Picks reach this far, in millimetres of paper, at the editor's first scale.
        const val REACH_MM = 8.0
    }
}
