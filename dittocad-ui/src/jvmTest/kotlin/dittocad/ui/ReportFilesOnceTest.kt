package dittocad.ui

import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.readBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A report holds a document's bytes once on the disk, however many reports keep them (owner, 2026-12-02: no large
 * files, nothing written that is not needed): the same bytes again are a link to the file kept before.
 */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class ReportFilesOnceTest {
    private val root = Files.createTempDirectory("report-files")
    private val folders = ReportFolders(root.toString(), "test", null, EmptyCoroutineContext) { Result.failure(IllegalStateException()) }

    @AfterTest
    fun cleanUp() = root.deleteRecursively()

    @Test
    fun theSameDocumentInTwoReportsIsOneFileOnTheDisk() {
        val bytes = "format: dittocad\nversion: 147\n".encodeToByteArray()
        val first = root.resolve("report-001").createDirectories().resolve(ReportFolders.DOCUMENT)
        val second = root.resolve("report-002").createDirectories().resolve(ReportFolders.BEFORE)
        val other = root.resolve("report-002").resolve(ReportFolders.DOCUMENT)
        folders.keep(root, first, bytes)
        folders.keep(root, second, bytes)
        folders.keep(root, other, "format: dittocad\nversion: 146\n".encodeToByteArray())
        assertTrue(Files.isSameFile(first, second), "the same bytes are kept once")
        assertContentEquals(bytes, second.readBytes())
        assertFalse(Files.isSameFile(first, other), "other bytes of the same size are their own file")
    }
}
