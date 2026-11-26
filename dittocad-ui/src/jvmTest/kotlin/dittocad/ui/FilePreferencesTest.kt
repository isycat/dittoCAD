package dittocad.ui

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A choice kept returns at once, its file written on a thread of its own, never the caller's: a file opened wrote the
 * recent files on the window's thread, which stood in creating and moving the file (PC, 2026-11-26). Read again, the
 * file holds every choice kept.
 */
class FilePreferencesTest {
    @Test
    fun aChoiceKeptIsWrittenOffTheCallersThreadAndReadBackWhole() {
        val folder = Files.createTempDirectory("preferences")
        val file = folder.resolve("preferences.properties")
        val held = CountDownLatch(1)
        val writing = CountDownLatch(1)
        FilePreferences.beforeWrite = {
            writing.countDown()
            held.await()
        }
        try {
            val preferences = FilePreferences(file)
            preferences["files.recent"] = "a.step"
            preferences["theme"] = "dark"
            assertEquals("dark", preferences["theme"], "kept at once")
            assertTrue(writing.await(WAIT_SECONDS, TimeUnit.SECONDS), "written on its own thread")
            assertFalse(Files.exists(file), "not written on the caller's thread, whose set returned while the write is held")
            held.countDown()
            val again = FilePreferences(file)
            assertEquals("a.step", again["files.recent"])
            assertEquals("dark", again["theme"])
        } finally {
            held.countDown()
            FilePreferences.beforeWrite = {}
            FilePreferences.settle()
            folder.toFile().deleteRecursively()
        }
    }

    private companion object {
        const val WAIT_SECONDS = 10L
    }
}
