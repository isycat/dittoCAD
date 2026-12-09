package dittocad.render

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** wgpu started ahead, then the context made on a thread of its own, in a JVM of its own as the app's is. */
class GpuAheadTest {
    @Test
    fun aContextMadeAfterWgpuWasStartedAheadIsMade() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val process = ProcessBuilder(
            java,
            "--enable-native-access=ALL-UNNAMED",
            "-Djava.awt.headless=true",
            "-Djava.library.path=" + System.getProperty("java.library.path"),
            "-Dorg.lwjgl.system.SharedLibraryExtractPath=" + System.getProperty("org.lwjgl.system.SharedLibraryExtractPath"),
            "-cp",
            System.getProperty("java.class.path"),
            AheadThenOffscreen::class.java.name,
        ).redirectErrorStream(true).start()
        val said = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), "the context was not made after wgpu was started ahead:\n$said")
    }
}

/** Starts wgpu ahead, then makes the off-screen context, which takes what was started ahead once it is made, as the app does with its window's. */
object AheadThenOffscreen {
    @JvmStatic
    fun main(args: Array<String>) {
        startGpuAhead()
        Offscreen.start()
        Runtime.getRuntime().halt(0)
    }
}
