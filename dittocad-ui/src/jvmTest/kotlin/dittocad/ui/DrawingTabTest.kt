package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import dittocad.drawing.SheetLayout
import dittocad.kernel.math.Vec2
import dittocad.model.document.DimensionKind
import dittocad.model.document.DrawingId
import dittocad.model.document.EdgeAnchor
import dittocad.model.document.EdgePoint
import dittocad.model.document.ViewKind
import dittocad.model.document.ViewSide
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
        val corners = front.shown.picks.corners.map { front.onSheet(it.at) }.distinctBy { it.x.toInt() to it.y.toInt() }
        editor.measure(true)
        editor.click(corners[0])
        editor.click(corners.drop(1).first { it.distanceTo(corners[0]) > 2 * REACH_MM })
        val dimension = session.document.drawing(id).dimensions.single()
        assertTrue(dimension.kind is DimensionKind.Distance)
        assertTrue(assertNotNull(session.drawn(id)).drawn.dimensions.single().value > 0.0)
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
    fun theDrawingsTabShowsItsSheetAndExportsPdfAndDxf() = uiTest {
        setContent { App(workspace) }
        newDrawing()
        waitForIdle()
        onNode(hasTestTag(DRAWING_SHEET)).assertExists()
        onNode(hasTestTag(DRAWING_PANEL)).assertExists()
        assertTrue(workspace.runCommand(DrawingCommands.EXPORT_PDF))
        waitUntil(timeoutMillis = HANDED_OFF) { files.texts.size == 1 }
        assertTrue(workspace.runCommand(DrawingCommands.EXPORT_DXF))
        waitUntil(timeoutMillis = HANDED_OFF) { files.texts.size == 2 }
        assertEquals(listOf(FileForm.PDF, FileForm.DXF), files.forms)
        assertTrue(files.texts[0].startsWith("%PDF"))
        assertTrue("ENTITIES" in files.texts[1])
    }

    private companion object {
        // Picks reach this far, in millimetres of paper, at the editor's first scale.
        const val REACH_MM = 8.0
    }
}
