package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import dittocad.model.document.DocumentFormat
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * F12, rebindable as every key, files a bug report from inside the app: a screenshot of the window's own pixels, taken
 * before the dialog opens, cropped by a drag, with what went wrong typed at once, saved in a numbered folder with the
 * document, the build and this run's errors (owner, 2026-11-16).
 */
@OptIn(ExperimentalTestApi::class)
class BugReportTest {
    private val root: Path = Files.createTempDirectory("bug-reports")
    private val folder = root.resolve("reports")
    private val log = root.resolve("errors.log").also {
        it.writeText("${ReportFolders.RUN_STARTED} before\nan old error\n${ReportFolders.RUN_STARTED} now\nthis run's error\n")
    }
    private var takes = 0
    private val screenshot by lazy { picture() }
    private val session = Session(SampleModel.document(), SampleModel.TITLE)

    private fun workspace(take: () -> Result<ImageBitmap> = { Result.success(screenshot) }) = Workspace(
        session,
        // Captured and written on the test's own thread: done once the interface is idle, with no waiting on time.
        bugReports = ReportFolders(folder.toString(), BUILD, log, EmptyCoroutineContext) {
            takes++
            take()
        },
    )

    /** The test's folder goes with it, passed or failed. */
    @AfterTest
    fun removeFolder() {
        root.toFile().deleteRecursively()
    }

    @Test
    fun aDragCropsBetweenItsCornersInEitherOrderWithinThePicture() {
        assertEquals(Crop(10, 20, 110, 70), Crop.between(110 to 70, 10 to 20, WIDTH, HEIGHT))
        assertEquals(Crop(0, 0, WIDTH, 50), Crop.between(-30 to -5, 999 to 50, WIDTH, HEIGHT), "kept within the picture")
        assertNull(Crop.between(40 to 40, 43 to 90, WIDTH, HEIGHT), "a click, not a drag")
    }

    @Test
    fun aReportWhosePartCannotBeWrittenKeepsTheRestAndSaysWhatWasNotKept() = uiTest {
        // An error log that cannot be read: the report is still kept whole, its other parts with it.
        val unreadable = root.resolve("log-folder").also { Files.createDirectories(it) }
        val place = ReportFolders(folder.toString(), BUILD, unreadable, EmptyCoroutineContext) { Result.success(screenshot) }
        val draft = ReportDraft(screenshot, null, ReportContext.ofFailure(session, session.saving(), session.saving()))
        val filed = place.write(BugReport("The fillet vanished", null, draft), folder.toString())
        val report = Path.of(filed.place)
        val text = report.resolve(ReportFolders.REPORT).readText()
        assertTrue("The fillet vanished" in text, text)
        assertTrue("- Not kept: ${ReportFolders.ERRORS}:" in text, text)
        assertTrue(report.resolve(ReportFolders.SCREENSHOT).exists() && report.resolve(ReportFolders.DOCUMENT).exists(), "the rest kept")
        assertFalse(report.resolve(ReportFolders.ERRORS).exists())
    }

    @Test
    fun f12ReportsABugAndCanBeRebound() {
        val workspace = workspace()
        assertEquals("F12", workspace.keymap.keysFor(ReportCommands.REPORT_BUG))
        assertEquals(ReportCommands.REPORT_BUG, workspace.keymap.commandFor("F12"))
        assertTrue(ReportCommands.REPORT_BUG in Commands.MENU.flatten(), "in the menu")
        assertFalse(Workspace(session).available(ReportCommands.REPORT_BUG), "only where the platform keeps reports")
    }

    @Test
    fun aReportKeepsTheCropTheDescriptionTheDocumentAndThisRunsErrors() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runKeys("F12"))
        waitForIdle()
        assertTrue(workspace.reporting?.draft != null)
        assertEquals(1, takes, "the screenshot is taken before the dialog opens")
        onNode(hasTestTag(BUG_REPORT_DIALOG)).assertExists()
        onNode(textOf(hasTestTag(BUG_REPORT_DESCRIPTION))).assertIsFocused()
        onNode(textOf(hasTestTag(BUG_REPORT_DESCRIPTION))).performTextInput("The fillet vanished")
        onNode(hasTestTag(BUG_REPORT_SCREENSHOT)).performTouchInput { swipe(Offset(20f, 10f), Offset(120f, 70f)) }
        onNode(hasText("Cropped to", substring = true)).assertExists()
        onNode(hasText(Language.spoken.saveReport())).performClick()
        val report = folder.resolve("report-001")
        waitForIdle()
        assertTrue(report.resolve(ReportFolders.REPORT).exists())
        assertNull(workspace.reporting?.draft, "the dialog closed")
        val text = report.resolve(ReportFolders.REPORT).readText()
        assertTrue("# Bug report 1" in text, text)
        assertTrue("The fillet vanished" in text, text)
        assertTrue(BUILD in text, text)
        assertTrue(SampleModel.TITLE in text, text)
        val png = assertNotNull(ImageIO.read(report.resolve(ReportFolders.SCREENSHOT).toFile()))
        assertTrue(abs(png.width - 100) <= 2 && abs(png.height - 60) <= 2, "${png.width} × ${png.height}: $text")
        // The crop's top left is the picture's red quarter; outside it is blue.
        assertEquals(java.awt.Color.RED.rgb, png.getRGB(5, 5))
        assertEquals(session.saving(), DocumentFormat.decode(report.resolve(ReportFolders.DOCUMENT).readText()))
        assertEquals("${ReportFolders.RUN_STARTED} now\nthis run's error\n", report.resolve(ReportFolders.ERRORS).readText())
        waitForIdle()
        assertTrue(workspace.notices.of(workspace.shown)?.text?.startsWith("Bug report 1 saved") == true)

        // Ctrl+Enter files the next, numbered after it, the whole window kept where nothing is cropped.
        assertTrue(workspace.runKeys("F12"))
        waitForIdle()
        assertTrue(workspace.reporting?.draft != null)
        onNode(textOf(hasTestTag(BUG_REPORT_DESCRIPTION))).performTextInput("Again")
        onNode(textOf(hasTestTag(BUG_REPORT_DESCRIPTION))).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        val next = folder.resolve("report-002")
        waitForIdle()
        assertTrue(next.resolve(ReportFolders.REPORT).exists())
        val whole = assertNotNull(ImageIO.read(next.resolve(ReportFolders.SCREENSHOT).toFile()))
        assertEquals(WIDTH to HEIGHT, whole.width to whole.height)
    }

    /** Owner, 2026-11-26 (UX-25): in a short window, with a tall screenshot and a long description, the buttons keep their size. */
    @Test
    fun theButtonsKeepTheirSizeInAShortWindow() = uiTest {
        val workspace = workspace { Result.success(ImageBitmap(1900, 2000)) }
        setContent { Box(Modifier.size(1000.dp, 520.dp)) { DittoScreen(workspace) } }
        assertTrue(workspace.runKeys("F12"))
        waitForIdle()
        onNode(textOf(hasTestTag(BUG_REPORT_DESCRIPTION))).performTextInput((1..12).joinToString("\n") { "line $it of what went wrong" })
        waitForIdle()
        val dialog = onNode(hasTestTag(BUG_REPORT_DIALOG)).getBoundsInRoot()
        val save = onNode(hasText(Language.spoken.saveReport())).getBoundsInRoot()
        assertTrue(save.bottom - save.top >= 32.dp, "Save keeps its height: ${save.bottom - save.top}")
        assertTrue(save.bottom <= dialog.bottom && save.top >= dialog.top, "and stands inside the dialog: $save in $dialog")
    }

    @Test
    fun escapeClosesTheDialogAndSavesNothing() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(ReportCommands.REPORT_BUG))
        waitForIdle()
        assertTrue(workspace.reporting?.draft != null)
        onNode(textOf(hasTestTag(BUG_REPORT_DESCRIPTION))).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertNull(workspace.reporting?.draft)
        assertFalse(folder.exists(), "nothing written")
    }

    /**
     * Report 1 (2026-11-17). The window as F12
     * and Cancel leave it is the window as it was, pixel for pixel, and nothing darkens it as the screenshot is taken.
     */
    @Test
    fun f12ThenCancelLeavesTheWindowAsItWas() = uiTest {
        var shownAsTaken: ImageBitmap? = null
        val workspace = workspace {
            shownAsTaken = onRoot().captureToImage()
            Result.success(screenshot)
        }
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val before = onRoot().captureToImage()
        assertTrue(workspace.runCommand(ReportCommands.REPORT_BUG))
        waitForIdle()
        assertTrue(workspace.reporting?.draft != null)
        assertTrue(samePixels(before, assertNotNull(shownAsTaken)), "nothing darkens the window as its pixels are taken")
        onNode(hasText("Cancel") and hasClickAction()).performClick()
        waitForIdle()
        assertNull(workspace.reporting?.draft)
        assertTrue(samePixels(before, onRoot().captureToImage()), "Cancel leaves the window as it was")
    }

    private fun samePixels(a: ImageBitmap, b: ImageBitmap): Boolean {
        if (a.width != b.width || a.height != b.height) return false
        val (one, other) = IntArray(a.width * a.height) to IntArray(b.width * b.height)
        a.readPixels(one)
        b.readPixels(other)
        return one.contentEquals(other)
    }

    @Test
    fun aWindowThatCannotBeTakenStillFilesTheReportAndSaysWhy() = uiTest {
        val workspace = workspace { Result.failure(IllegalStateException("the window is not open")) }
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(ReportCommands.REPORT_BUG))
        waitForIdle()
        assertTrue(workspace.reporting?.draft != null)
        onNode(hasText("No screenshot: the window is not open")).assertExists()
        onNode(hasText(Language.spoken.saveReport())).performClick()
        val report = folder.resolve("report-001")
        waitForIdle()
        assertTrue(report.resolve(ReportFolders.REPORT).exists())
        assertFalse(report.resolve(ReportFolders.SCREENSHOT).exists())
        assertTrue("No screenshot: the window is not open" in report.resolve(ReportFolders.REPORT).readText())
    }

    @Test
    fun theFolderIsChosenInSettingsAndBlankGoesBackToTheDefault() {
        val workspace = workspace()
        val reporting = assertNotNull(workspace.reporting)
        assertEquals(folder.toString(), reporting.folder)
        reporting.choose(root.resolve("elsewhere").toString())
        assertEquals(root.resolve("elsewhere").toString(), reporting.folder)
        reporting.choose(" ")
        assertEquals(folder.toString(), reporting.folder)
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
        const val BUILD = "commit test-build"
    }
}
