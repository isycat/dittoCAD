package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.withKeyDown
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The bug report's screenshot is marked up before it is filed (owner, 2026-12-02: circle things, not only crop): pen,
 * highlighter, arrow, rectangle, ellipse, text, pixelate and redact, each mark editable until filing and each change
 * one undo step, drawn into the filed screenshot by the same code that drew it in the dialog. Ported from moonshine.
 */
@OptIn(ExperimentalTestApi::class)
class ReportMarkupTest {
    private val root: Path = Files.createTempDirectory("markup-reports")
    private val folder = root.resolve("reports")
    private val session = Session(SampleModel.document(), SampleModel.TITLE)

    private fun workspace() = Workspace(
        session,
        bugReports = ReportFolders(folder.toString(), "commit test", null, EmptyCoroutineContext) { Result.success(picture()) },
    )

    @AfterTest
    fun removeFolder() {
        root.toFile().deleteRecursively()
    }

    @Test
    fun eachChangeIsOneUndoStepAndADragOneChange() {
        val markup = Markup(WIDTH, HEIGHT)
        val box = BoxMark(markup.id(), MarkKind.ELLIPSE, Offset(10f, 10f), Offset(60f, 40f), Color.Red, 4f)
        markup.add(box)
        markup.begin()
        markup.live(markup.withMark(box.moved(Offset(5f, 0f))))
        markup.live(markup.withMark(box.moved(Offset(20f, 0f))))
        markup.commit("Move ellipse")
        assertEquals(Offset(30f, 10f), (markup.marks.single() as BoxMark).a)
        assertEquals("Move ellipse", markup.undoName)
        markup.undo()
        assertEquals(box, markup.marks.single(), "the whole drag undone at once")
        markup.undo()
        assertTrue(markup.marks.isEmpty())
        markup.redo()
        assertEquals(box, markup.marks.single())
        markup.cropTo(Crop(0, 0, 100, 50))
        markup.undo()
        assertNull(markup.crop, "a crop is a step too")
    }

    @Test
    fun aTextLeftEmptyLeavesNothingAndEscapeMidDragTakesItBack() {
        val markup = Markup(WIDTH, HEIGHT)
        markup.startText(TextMark(markup.id(), Offset(5f, 5f), "", Color.Red, 20f), new = true)
        markup.finishText()
        assertTrue(markup.marks.isEmpty())
        assertFalse(markup.canUndo, "nothing to undo")
        markup.begin()
        markup.live(markup.withMark(BoxMark(markup.id(), MarkKind.RECTANGLE, Offset(1f, 1f), Offset(50f, 50f), Color.Red, 2f)))
        markup.abandon()
        assertTrue(markup.marks.isEmpty())
        assertFalse(markup.canUndo)
    }

    @Test
    fun aMarkIsPickedOnItsLineAndAnArrowKeepsFortyFiveDegreeStepsWithShift() {
        val ring = BoxMark(1, MarkKind.ELLIPSE, Offset(0f, 0f), Offset(100f, 50f), Color.Red, 4f)
        assertTrue(ring.hit(Offset(100f, 25f), 2f), "on its line")
        assertFalse(ring.hit(Offset(50f, 25f), 2f), "not inside an outline")
        val arrow = ArrowMark(2, Offset(0f, 0f), Offset(10f, 10f), Color.Red, 2f).reshaped(1, Offset(100f, 90f), square = true)
        assertIs<ArrowMark>(arrow)
        assertEquals(arrow.to.x, arrow.to.y, 0.01f)
    }

    /** Ellipse by its key, a drag on the screenshot, undone and redone by the keys, then filed: the screenshot shows it. */
    @Test
    fun aMarkDrawnInTheDialogIsFiledDrawnIntoTheScreenshot() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runKeys("F12"))
        waitForIdle()
        val reporting = assertNotNull(workspace.reporting)
        val markup = assertNotNull(reporting.draft?.markup)
        assertFalse(workspace.runKeys("E"), "a letter types into the description, which has the keyboard at first")
        onNode(hasTestTag(BUG_REPORT_SCREENSHOT)).requestFocus()
        waitForIdle()
        assertTrue(workspace.runKeys("E"), "the ellipse's key, while the picture has the keyboard")
        assertEquals(MarkupTool.ELLIPSE, reporting.style.tool)
        onNode(hasTestTag(BUG_REPORT_SCREENSHOT)).performTouchInput { swipe(Offset(20f, 20f), Offset(120f, 80f)) }
        waitForIdle()
        assertEquals(MarkKind.ELLIPSE, markup.marks.single().kind)
        assertNull(markup.crop, "drawing does not crop")
        assertTrue(workspace.runKeys("Ctrl+Z"))
        assertTrue(markup.marks.isEmpty(), "Ctrl+Z undoes the mark, not the document")
        assertTrue(workspace.runKeys("Ctrl+Y"))
        assertEquals(1, markup.marks.size)
        onNode(textOf(hasTestTag(BUG_REPORT_DESCRIPTION))).performTextInput("This one")
        onNode(hasText(Language.spoken.saveReport())).performClick()
        waitForIdle()
        val report = folder.resolve("report-001")
        val text = report.resolve(ReportFolders.REPORT).readText()
        assertTrue("Marked up in ${ReportFolders.SCREENSHOT}" in text && "ellipse" in text, text)
        val marked = assertNotNull(ImageIO.read(report.resolve(ReportFolders.SCREENSHOT).toFile()))
        val original = assertNotNull(ImageIO.read(report.resolve(ReportFolders.ORIGINAL).toFile()))
        val ring = assertIs<BoxMark>(markup.marks.single()).area
        val (x, y) = ring.left.toInt() to ring.center.y.toInt()
        assertNotEquals(original.getRGB(x, y), marked.getRGB(x, y), "the ellipse's left edge is drawn in")
        assertEquals(original.getRGB(x + 2, 2), marked.getRGB(x + 2, 2), "away from it the picture is as it was")
    }

    /** Text: a click where it goes, the words typed at once, Enter ends it as one undo step. */
    @Test
    fun aTextIsTypedWhereClickedAndEnterEndsIt() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runKeys("F12"))
        waitForIdle()
        val markup = assertNotNull(workspace.reporting?.draft?.markup)
        onNode(hasTestTag(BUG_REPORT_SCREENSHOT)).requestFocus()
        waitForIdle()
        assertTrue(workspace.runKeys("T"))
        onNode(hasTestTag(BUG_REPORT_SCREENSHOT)).performClick()
        waitForIdle()
        onNode(hasTestTag(TEXT_MARK)).performTextInput("here\n")
        waitForIdle()
        assertEquals("here", assertIs<TextMark>(markup.marks.single()).text)
        assertNull(markup.editing, "Enter ended it")
        assertEquals("Add text", markup.undoName)
    }

    /** The report stands in a layer of its own: its keys, pressed there, are its marks', but a letter typed in its words is a letter. */
    @Test
    fun keysPressedInTheReportReachItsMarks() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runKeys("F12"))
        waitForIdle()
        val reporting = assertNotNull(workspace.reporting)
        val markup = assertNotNull(reporting.draft?.markup)
        assertTrue(workspace.keysOwned, "the report has the keyboard")
        markup.add(BoxMark(markup.id(), MarkKind.REDACT, Offset(0f, 0f), Offset(50f, 50f), Color.Black, 2f))
        val tool = reporting.style.tool
        onNode(textOf(hasTestTag(BUG_REPORT_DESCRIPTION))).performKeyInput { pressKey(Key.E) }
        waitForIdle()
        assertEquals(tool, reporting.style.tool, "a letter typed in the description chooses no tool")
        val picture = onNode(hasTestTag(BUG_REPORT_SCREENSHOT))
        picture.requestFocus()
        picture.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        waitForIdle()
        assertEquals(0, markup.marks.size, "Ctrl+Z took the mark away")
        picture.performKeyInput { pressKey(Key.R) }
        waitForIdle()
        assertEquals(MarkupTool.RECTANGLE, reporting.style.tool)
    }

    @Test
    fun aRedactedReportKeepsNoUnmarkedPicture() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runKeys("F12"))
        waitForIdle()
        val markup = assertNotNull(workspace.reporting?.draft?.markup)
        markup.add(BoxMark(markup.id(), MarkKind.REDACT, Offset(0f, 0f), Offset(50f, 50f), Color.Black, 2f))
        onNode(hasText(Language.spoken.saveReport())).performClick()
        waitForIdle()
        val report = folder.resolve("report-001")
        assertTrue(report.resolve(ReportFolders.SCREENSHOT).exists())
        assertFalse(report.resolve(ReportFolders.ORIGINAL).exists(), "what is redacted stays hidden")
        val png = assertNotNull(ImageIO.read(report.resolve(ReportFolders.SCREENSHOT).toFile()))
        assertEquals(java.awt.Color.BLACK.rgb, png.getRGB(10, 10))
    }

    /** A picture [WIDTH] by [HEIGHT], red in its top left quarter and blue elsewhere. */
    private fun picture() = ImageBitmap(WIDTH, HEIGHT).also { image ->
        Canvas(image).apply {
            drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), Paint().apply { color = Color.Blue })
            drawRect(0f, 0f, WIDTH / 2f, HEIGHT / 2f, Paint().apply { color = Color.Red })
        }
    }

    private companion object {
        const val WIDTH = 200
        const val HEIGHT = 100
    }
}
