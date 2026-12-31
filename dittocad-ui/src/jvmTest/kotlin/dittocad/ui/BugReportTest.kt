package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import dittocad.model.document.DocumentFormat
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import toolkit.bugs.BugFiling
import toolkit.bugs.BugMark
import toolkit.bugs.BugSource
import toolkit.bugs.Feedback
import toolkit.bugs.FeedbackType
import toolkit.bugs.PixelArea
import toolkit.ui.MarkKind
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

/** The feedback card's picture, as the host marks it. */
internal const val FEEDBACK_PICTURE = "bug-report-picture"

/** The field of the feedback card its words are written in, which has the keyboard. */
@OptIn(ExperimentalTestApi::class)
internal val FEEDBACK_WORDS =
    hasSetTextAction() and isFocused() and !SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)

/**
 * F12, rebindable as every key, files a bug report from inside the app: a screenshot of the window's own pixels, taken
 * before the dialog opens, cropped by a drag, with what went wrong typed at once, saved in a numbered folder with the
 * document, the build and this run's errors.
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
    fun aReportWhosePartCannotBeWrittenKeepsTheRestAndSaysWhatWasNotKept() = uiTest {
        // A file whose name the disk refuses: the report is still kept whole, its other parts with it.
        val place = ReportFolders(folder.toString(), BUILD, log, EmptyCoroutineContext) { Result.success(screenshot) }
        val source =
            BugSource("dittocad", BUILD, attachments = { mapOf("missing/part.txt" to byteArrayOf(1), "note.txt" to byteArrayOf(2)) })
        val whole = PixelArea(0, 0, WIDTH, HEIGHT)
        val picture = byteArrayOf(3)
        val report = Path.of(
            place.filer { folder.toString() }
                .file("The fillet vanished", source, whole, whole, picture, picture, null, emptyList(), Feedback(FeedbackType.BUG)),
        )
        val text = report.resolve(ReportFolders.REPORT).readText()
        assertTrue("The fillet vanished" in text, text)
        assertTrue("- Not kept: missing/part.txt:" in text, text)
        assertTrue("- Kind: Bug" in text, text)
        assertTrue(report.resolve(ReportFolders.SCREENSHOT).exists() && report.resolve("note.txt").exists(), "the rest kept")
    }

    @Test
    fun f12ReportsABugAndCanBeRebound() {
        val workspace = workspace()
        assertEquals("F12", workspace.keymap.keysFor(ReportCommands.REPORT_BUG))
        assertEquals(ReportCommands.REPORT_BUG, workspace.keymap.commandFor("F12"))
        assertFalse(Workspace(session).available(ReportCommands.REPORT_BUG), "only where the platform keeps reports")
    }

    @Test
    fun theMenuHasItOnceWithItsKeysAlsoOnTheStartTabAndItOpensTheCard() = uiTest {
        val workspace = workspace()
        workspace.keymap.bind(ReportCommands.REPORT_BUG, "F9")
        setContent { DittoScreen(workspace) }
        listOf({}, { workspace.openStart() }).forEach { shown ->
            shown()
            waitForIdle()
            onNodeWithContentDescription("The menu", substring = true).performClick()
            waitForIdle()
            onAllNodesWithText("$REPORT_TITLE…").assertCountEquals(1)
            onAllNodesWithText("F9", useUnmergedTree = true).onFirst().assertExists()
            onNodeWithText("$REPORT_TITLE…").performClick()
            waitForIdle()
            val card = checkNotNull(workspace.reporting?.card)
            assertTrue(card.draft != null, "the card is open")
            card.cancel()
            waitForIdle()
        }
    }

    @Test
    fun aReportKeepsTheCropTheDescriptionTheDocumentAndThisRunsErrors() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runKeys("F12"))
        waitForIdle()
        assertTrue(workspace.reporting?.card?.draft != null)
        assertEquals(1, takes, "the screenshot is taken before the dialog opens")
        onNode(hasTestTag(FEEDBACK_PICTURE)).assertExists()
        onNode(FEEDBACK_WORDS).performTextInput("The fillet vanished")
        onNode(hasTestTag(FEEDBACK_PICTURE)).performTouchInput {
            swipe(Offset(width * 0.1f, height * 0.1f), Offset(width * 0.6f, height * 0.7f))
        }
        onNode(hasText("Keeping", substring = true)).assertExists()
        onNode(hasText("Bug") and hasClickAction()).performClick()
        onNode(hasText(ATTACH_DOCUMENT)).performClick()
        onNode(hasText(SAVE) and hasClickAction()).performClick()
        val report = folder.resolve("report-001")
        waitForIdle()
        waitUntil { report.resolve(ReportFolders.REPORT).exists() }
        assertNull(workspace.reporting?.card?.draft, "the dialog closed")
        val text = report.resolve(ReportFolders.REPORT).readText()
        assertTrue("# Bug report 1" in text, text)
        assertTrue("The fillet vanished" in text, text)
        assertTrue(BUILD in text, text)
        assertTrue(SampleModel.TITLE in text, text)
        val png = assertNotNull(ImageIO.read(report.resolve(ReportFolders.SCREENSHOT).toFile()))
        assertTrue(abs(png.width - WIDTH / 2) <= 2 && abs(png.height - HEIGHT * 3 / 5) <= 2, "${png.width} × ${png.height}: $text")
        // The crop's top left is the picture's red quarter; outside it is blue.
        assertEquals(java.awt.Color.RED.rgb, png.getRGB(5, 5))
        assertEquals(session.saving(), DocumentFormat.decode(report.resolve(ReportFolders.DOCUMENT).readText()))
        assertEquals("${ReportFolders.RUN_STARTED} now\nthis run's error\n", report.resolve(ReportFolders.ERRORS).readText())

        // Enter files the next, numbered after it, the whole window kept where nothing is cropped, no document where it is not ticked.
        assertTrue(workspace.runKeys("F12"))
        waitForIdle()
        onNode(FEEDBACK_WORDS).performTextInput("Again")
        onNode(hasText("Bug") and hasClickAction()).performClick()
        onNode(hasSetTextAction() and hasText("Again")).performClick()
        onNode(FEEDBACK_WORDS).performKeyInput { pressKey(Key.Enter) }
        val next = folder.resolve("report-002")
        waitUntil { next.resolve(ReportFolders.REPORT).exists() }
        assertFalse(next.resolve(ReportFolders.DOCUMENT).exists(), "sent only where it is ticked")
        val whole = assertNotNull(ImageIO.read(next.resolve(ReportFolders.SCREENSHOT).toFile()))
        assertEquals(WIDTH to HEIGHT, whole.width to whole.height)
    }

    @Test
    fun escapeClosesTheDialogAndSavesNothing() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(ReportCommands.REPORT_BUG))
        waitForIdle()
        assertTrue(workspace.reporting?.card?.draft != null)
        onNode(FEEDBACK_WORDS).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertNull(workspace.reporting?.card?.draft)
        assertFalse(folder.exists(), "nothing written")
    }

    /**
     * Report 1: the window went dark before F12 and after Cancel. The window as F12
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
        assertTrue(workspace.reporting?.card?.draft != null)
        assertTrue(samePixels(before, assertNotNull(shownAsTaken)), "nothing darkens the window as its pixels are taken")
        onNode(hasText("Cancel") and hasClickAction()).performClick()
        waitForIdle()
        assertNull(workspace.reporting?.card?.draft)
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
        assertTrue(workspace.reporting?.card?.draft != null)
        onNode(hasText("The window's picture could not be taken: the window is not open")).assertExists()
        onNode(FEEDBACK_WORDS).performTextInput("It vanished")
        onNode(hasText("Bug") and hasClickAction()).performClick()
        onNode(hasText(SAVE) and hasClickAction()).performClick()
        val report = folder.resolve("report-001")
        waitUntil { report.resolve(ReportFolders.REPORT).exists() }
        assertTrue("It vanished" in report.resolve(ReportFolders.REPORT).readText())
    }

    @Test
    fun aHidingMarkKeepsNoUnmarkedPicture() = uiTest {
        val place = ReportFolders(folder.toString(), BUILD, null, EmptyCoroutineContext) { Result.success(screenshot) }
        val whole = PixelArea(0, 0, WIDTH, HEIGHT)
        val part = PixelArea(10, 20, 50, 40)
        val picture = pngOf(screenshot)
        fun filed(kind: MarkKind) = Path.of(
            place.filer { folder.toString() }.file(
                "Here",
                BugSource(
                    "dittocad",
                    BUILD,
                ),
                whole, part, picture, picture, picture, listOf(BugMark(kind.id, part)), Feedback(FeedbackType.BUG),
            ),
        )
        assertFalse(filed(MarkKind.REDACT).resolve(ReportFolders.ORIGINAL).exists())
        val unmarked = ImageIO.read(filed(MarkKind.PEN).resolve(ReportFolders.ORIGINAL).toFile())
        assertEquals(part.width to part.height, unmarked.width to unmarked.height, "cut to the part kept")
    }

    @Test
    fun theFolderIsChosenInSettingsAndBlankGoesBackToTheDefault() {
        val workspace = workspace()
        val reports = assertNotNull(workspace.reporting?.kept)
        assertEquals(folder.toString(), reports.folder)
        reports.choose(root.resolve("elsewhere").toString())
        assertEquals(root.resolve("elsewhere").toString(), reports.folder)
        reports.choose(" ")
        assertEquals(folder.toString(), reports.folder)
    }

    /** Where a page keeps nothing, a report still carries the build, what the app held and, ticked, the document. */
    @Test
    fun whereReportsAreSentAloneNothingIsKeptAndSettingsOfferNoFolder() = uiTest {
        val workspace = Workspace(session, bugReports = SentReportPlace(BUILD))
        assertTrue(workspace.available(ReportCommands.REPORT_BUG))
        assertNull(workspace.reporting?.kept)
        val own = Language.spoken.bugReports()
        fun offered(of: Workspace) = generalSections(of).any { it.name == own }
        assertTrue(offered(workspace()))
        assertFalse(offered(workspace), "no folder to choose")
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val source = assertNotNull(BugFiling.source)
        assertNull(BugFiling.filer, "nothing to save it with")
        assertEquals(BUILD, source.version)
        val held = source.attachments()
        assertEquals(setOf(BugReporting.STATE_NAME), held.keys)
        assertTrue(SampleModel.TITLE in held.getValue(BugReporting.STATE_NAME).decodeToString())
        val sent = assertNotNull(source.document()).take()()
        assertEquals(session.saving(), DocumentFormat.decode(sent.getValue(BugReporting.DOCUMENT_NAME).decodeToString()))
    }

    private fun pngOf(image: ImageBitmap) =
        checkNotNull(Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)).bytes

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
        const val ATTACH_DOCUMENT = "Attach the document"
        const val SAVE = "Save feedback"
    }
}
