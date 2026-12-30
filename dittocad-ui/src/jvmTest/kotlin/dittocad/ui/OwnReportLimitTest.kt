package dittocad.ui

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Failures the app files itself stay within a size and an age; what a person filed, or an earlier build did, is never touched. */
@OptIn(ExperimentalPathApi::class)
class OwnReportLimitTest {
    private val root: Path = Files.createTempDirectory("report-limit")
    private val now = Instant.parse("2027-01-01T00:00:00Z")

    @AfterTest
    fun removed() = root.deleteRecursively()

    private fun report(number: Int, size: Int, head: String = "- ${ReportFolders.BY_ITSELF}", days: Long = 0) {
        val place = root.resolve("report-%03d".format(number)).createDirectories()
        place.resolve(ReportFolders.DOCUMENT).writeBytes(ByteArray(size))
        place.resolve(ReportFolders.SCREENSHOT).writeBytes(ByteArray(1))
        place.resolve(ReportFolders.REPORT).run {
            writeText("# Bug report $number\n\n$head\n\n## What went wrong\n\n- ${ReportFolders.BY_ITSELF}\n")
            setLastModifiedTime(FileTime.from(now - Duration.ofDays(days)))
        }
    }

    private fun documents() = root.toFile().listFiles().orEmpty()
        .filter { it.resolve(ReportFolders.DOCUMENT).exists() }.map { it.name.removePrefix("report-").toInt() }.sorted()

    private fun limit(bytes: Long) = OwnReportLimit(bytes, Duration.ofDays(60), always = 1, now = { now }).keep(root)

    @Test
    fun theOldestLoseTheirDocumentsPastTheSizeAndSaySo() {
        report(1, 400)
        report(2, 300)
        report(3, 200)
        limit(500)
        assertEquals(listOf(2, 3), documents())
        val first = root.resolve("report-001")
        assertTrue(first.resolve(ReportFolders.SCREENSHOT).exists())
        assertTrue(first.resolve(ReportFolders.REPORT).readText().endsWith("Removed to save space: ${ReportFolders.DOCUMENT}\n"))
        assertFalse(root.resolve("report-002").resolve(ReportFolders.REPORT).readText().contains("Removed"))
    }

    @Test
    fun theSameDocumentInSeveralReportsCountsOnce() {
        (1..4).forEach { report(it, 400) }
        limit(500)
        assertEquals(listOf(1, 2, 3, 4), documents())
    }

    @Test
    fun oldOnesGoByAgeAndTheNewestStaysWhateverItIs() {
        report(1, 10, days = 90)
        report(2, 11, days = 30)
        report(3, 900, days = 90)
        limit(5000)
        assertEquals(listOf(2, 3), documents())
    }

    @Test
    fun aPersonsReportsAndThoseOfEarlierBuildsStay() {
        report(1, 900, head = "- Kind: Bug", days = 900)
        report(2, 901, head = "- Showing: Model", days = 900)
        report(3, 10)
        report(4, 11)
        limit(1)
        assertEquals(listOf(1, 2, 4), documents())
    }
}
