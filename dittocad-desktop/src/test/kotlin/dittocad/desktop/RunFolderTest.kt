package dittocad.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * A check's own folder (RunFolder): gone when the run ends, whatever is written into it up to then, and the folders of
 * runs that ended without removing theirs (killed at a time limit) removed by the next run once a day old, never a
 * younger one, which may be a run still going, nor anything not named as a run's folder.
 */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class RunFolderTest {
    private val temp: Path = Files.createTempDirectory("run-folder-test")

    @AfterTest
    fun cleanUp() = temp.deleteRecursively()

    private fun aged(name: String, age: kotlin.time.Duration): Path = temp.resolve(name).createDirectories().also { folder ->
        folder.resolve("preferences.properties").writeText("x")
        val then = FileTime.from(Instant.now().minusSeconds(age.inWholeSeconds))
        Files.setLastModifiedTime(folder.resolve("preferences.properties"), then)
        Files.setLastModifiedTime(folder, then)
    }

    @Test
    fun aRunsFolderGoesWithEverythingInIt() {
        val run = RunFolder(PREFIX, temp)
        run.path.resolve("recovery").createDirectories().resolve("0-saved.dittocad").writeText("doc")
        run.path.resolve("preferences.properties").writeText("x")
        run.close()
        assertFalse(run.path.exists())
        run.close()
    }

    @Test
    fun foldersOfRunsADayOldGoAsARunStartsAndNothingElse() {
        val stale = aged("${PREFIX}123", 2.days)
        val running = aged("${PREFIX}456", 2.hours)
        val other = aged("someone-else123", 2.days)
        RunFolder(PREFIX, temp).close()
        assertFalse(stale.exists(), "a run's folder two days old")
        assertTrue(running.exists(), "a run's folder two hours old may be a run still going")
        assertTrue(other.exists(), "a folder not named as a run's")
    }

    private companion object {
        const val PREFIX = "dittocad-window-check"
    }
}
