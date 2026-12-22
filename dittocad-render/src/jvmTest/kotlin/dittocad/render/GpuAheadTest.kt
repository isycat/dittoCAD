package dittocad.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** wgpu started ahead, then the context made on a thread of its own, in a JVM of its own as the app's is. */
class GpuAheadTest {
    @Test
    fun aContextMadeAfterWgpuWasStartedAheadIsMade() {
        val process = ProcessBuilder(
            childJvm(
                AheadThenOffscreen::class.java.name,
                listOf(
                    "--enable-native-access=ALL-UNNAMED",
                    "-Djava.awt.headless=true",
                    "-Djava.library.path=" + System.getProperty("java.library.path"),
                    "-Dorg.lwjgl.system.SharedLibraryExtractPath=" + System.getProperty("org.lwjgl.system.SharedLibraryExtractPath"),
                ),
            ),
        ).redirectErrorStream(true).start()
        val said = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), "the context was not made after wgpu was started ahead:\n$said")
        assertTrue(USED in said, "the context was not made on what was started ahead:\n$said")
    }
}

private const val USED = "made on what was started ahead"

/** Starts wgpu ahead, then makes the off-screen context, which takes what was started ahead once it is made, as the app does with its window's. */
object AheadThenOffscreen {
    @JvmStatic
    fun main(args: Array<String>) {
        startGpuAhead()
        Offscreen.start()
        if (gpuAheadUsed) println(USED)
        Runtime.getRuntime().halt(0)
    }
}
