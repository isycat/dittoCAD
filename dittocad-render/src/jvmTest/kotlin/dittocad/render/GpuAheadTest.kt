package dittocad.render

import java.io.File
import java.util.concurrent.TimeUnit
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
        process.waitFor(2, TimeUnit.MINUTES)
        assertEquals(0, process.exitValue(), "the context was not made after wgpu was started ahead:\n$said")
    }
}

/** Starts wgpu ahead and waits for it, then makes the off-screen context, as the app does with its window's. */
object AheadThenOffscreen {
    @JvmStatic
    fun main(args: Array<String>) {
        startGpuAhead()
        while (gpuAheadTimes().second == 0L) Thread.onSpinWait()
        Offscreen.start()
        Runtime.getRuntime().halt(0)
    }
}
