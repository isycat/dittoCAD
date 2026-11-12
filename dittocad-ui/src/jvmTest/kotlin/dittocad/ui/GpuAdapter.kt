package dittocad.ui

import dittocad.render.Offscreen
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Whether this machine has a GPU adapter to draw with off-screen. Asked of a JVM of its own: where kool finds none, as
 * in a container with no GPU driver, the failure is thrown on a thread of WebGPU's own and ends the JVM it is in.
 */
private val adapterFound: Boolean by lazy {
    val java = File(System.getProperty("java.home"), "bin/java").path
    val kept = LIBRARY_PROPERTIES.mapNotNull { key -> System.getProperty(key)?.let { "-D$key=$it" } }
    val probe = ProcessBuilder(listOf(java) + kept + listOf("-cp", System.getProperty("java.class.path"), GpuProbe::class.java.name))
        .redirectErrorStream(true)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .start()
    val ended = probe.waitFor(PROBE_SECONDS, TimeUnit.SECONDS)
    if (!ended) probe.destroyForcibly()
    ended && probe.exitValue() == 0
}

/** Skips the test calling it, saying why, on a machine with no GPU adapter; GPU tests run wherever one is. */
internal fun assumeGpu() = assumeTrue(adapterFound) { "no GPU adapter on this machine: WebGPU found none to draw with" }

/** Makes kool's off-screen context and ends at once: with 0 where it could, otherwise not. */
object GpuProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        Offscreen.start()
        exitProcess(0)
    }
}

// Where the native libraries the context loads are found; how long the probe may take, in seconds.
private val LIBRARY_PROPERTIES = listOf("java.library.path", "org.lwjgl.system.SharedLibraryExtractPath")
private const val PROBE_SECONDS = 60L
