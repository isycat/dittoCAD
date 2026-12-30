package dittocad.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.addingAssembly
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
 * before the edit and after it, and the undo history, so the failure arrives with its own reproduction (the app does
 * these things itself, never handing her manual steps).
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

    @Test
    fun aLargeDocumentIsPackedAndReadsBackTheSame() = kotlinx.coroutines.test.runTest {
        val large = session.document.copy(parts = session.document.parts.map { it.copy(name = "x".repeat(2 shl 20)) })
        val context = ReportContext("Model", null, null, false, large, emptyList(), before = session.document)
        ReportFolders(folder.toString(), "test", null, EmptyCoroutineContext) { Result.failure(IllegalStateException("none")) }
            .write(FailureReport("failed", context), folder.toString())
        val report = folder.resolve("report-001")
        val packed = report.resolve(ReportFolders.DOCUMENT + ReportFolders.PACKED)
        assertTrue(Files.size(packed) < (1 shl 20), "a large document is packed")
        val text = java.util.zip.GZIPInputStream(Files.newInputStream(packed)).use { it.readBytes().decodeToString() }
        assertEquals(large, DocumentFormat.decode(text))
        assertTrue(report.resolve(ReportFolders.BEFORE).exists(), "a small one stays as it is")
        val said = report.resolve(ReportFolders.REPORT).readText()
        assertTrue("- ${ReportFolders.BY_ITSELF}" in said && "Packed with gzip: document.dittocad.gz" in said, said)
    }

    private fun depth(depth: String) {
        val block = session.part.features.single()
        session.update(block.id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = depth)) }
    }

    @Test
    fun anEditThatMakesAFeatureFailIsKeptWithTheDocumentsBeforeAndAfterIt() = uiTest {
        setContent { DittoScreen(workspace) }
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

    /**
     * A failure in another
     * part is named by that part's path through its assemblies and its own element.
     */
    @Test
    fun aFailureInAnotherPartNamesThatPartAndItsElement() = uiTest {
        val (withAssembly, gearbox) = session.document.addingAssembly("Gearbox")
        val (withCap, cap) = withAssembly.addingPart("Bracket", gearbox)
        session.changeDocument(
            withCap.updatingPart(cap) { it.adding("cap", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm")).first },
        )
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertEquals(PartId("P1"), session.document.parts.first().id)
        val failing = session.document.updatingPart(cap) { part ->
            part.updating(part.features.single().id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "tall")) }
        }
        session.changeDocument(failing)
        waitForIdle()
        val text = folder.resolve("report-001").resolve(ReportFolders.REPORT).readText()
        assertTrue("- Gearbox / Bracket / cap: " in text, text)
        assertFalse("- block: " in text, "not the part on screen's element of the same id: $text")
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
        setContent { DittoScreen(opened) }
        waitForIdle()
        assertTrue(failing.evaluation.problems.isNotEmpty())
        assertFalse(folder.exists())
    }
}
