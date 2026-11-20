package dittocad.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * An edit that makes something newly fail is kept as a report by the app itself, with no one asking: the document
 * before the edit and after it, and the undo history, so the failure arrives with its own reproduction (owner,
 * 2026-11-19: the app does these things itself, never handing her manual steps).
 */
@OptIn(ExperimentalTestApi::class)
class FailureReportTest {
    private val folder: Path = Files.createTempDirectory("failure-reports").resolve("reports")
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(
        session,
        bugReports = ReportFolders(folder.toString(), "commit test-build", null, EmptyCoroutineContext) {
            Result.failure(IllegalStateException("no window in a test"))
        },
    )

    private fun depth(depth: String) {
        val block = session.part.features.single()
        session.update(block.id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = depth)) }
    }

    @Test
    fun anEditThatMakesAFeatureFailIsKeptWithTheDocumentsBeforeAndAfterIt() = uiTest {
        setContent { App(workspace) }
        waitForIdle()
        assertEquals(emptyList(), session.evaluation.problems)
        val before = session.document
        depth("tall")
        waitForIdle()
        assertTrue(session.evaluation.problems.isNotEmpty(), "a block whose depth has no value fails")
        val report = folder.resolve("report-001")
        assertTrue(report.resolve(ReportFolders.REPORT).exists(), "kept without asking")
        assertEquals(before, DocumentFormat.decode(report.resolve(ReportFolders.BEFORE).readText()))
        assertEquals(session.document, DocumentFormat.decode(report.resolve(ReportFolders.DOCUMENT).readText()))
        assertTrue(report.resolve(ReportFolders.HISTORY).exists())
        val text = report.resolve(ReportFolders.REPORT).readText()
        assertTrue("filed this itself" in text && session.evaluation.problems.first().message in text, text)
        assertTrue(workspace.notices.of(workspace.shown) == null, "kept quietly: the failure shows already")

        // Failing on as it is edited again, or failing again after it held, the same failure is not kept twice.
        depth("-1 mm")
        depth("20 mm")
        depth("tall")
        waitForIdle()
        assertEquals(1, folder.listDirectoryEntries().size)
    }

    @Test
    fun whatTheDocumentOpenedWithIsNotReported() = uiTest {
        val failing = Session(
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "tall")).first,
            "block",
        )
        val opened = Workspace(
            failing,
            bugReports = ReportFolders(folder.toString(), "commit test-build", null, EmptyCoroutineContext) {
                Result.failure<ImageBitmap>(IllegalStateException("no window in a test"))
            },
        )
        setContent { App(opened) }
        waitForIdle()
        assertTrue(failing.evaluation.problems.isNotEmpty())
        assertFalse(folder.exists())
    }
}
