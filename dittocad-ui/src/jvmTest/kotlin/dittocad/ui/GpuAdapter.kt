package dittocad.ui

import dittocad.render.Offscreen
import java.io.File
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
    probe.waitFor() == 0
}

/**
 * Fails the test calling it, saying why, on a machine with no GPU adapter: a test that draws is never skipped. A machine
 * with no GPU takes the software one (in a container, `apt-get install -y mesa-vulkan-drivers`).
 */
internal fun requireGpu() = check(adapterFound) {
    "no GPU adapter on this machine: WebGPU found none to draw with; install one (apt-get install -y mesa-vulkan-drivers)"
}

/** Makes kool's off-screen context and ends at once: with 0 where it could, otherwise not. */
object GpuProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        Offscreen.start()
        exitProcess(0)
    }
}

// Where the native libraries the context loads are found.
private val LIBRARY_PROPERTIES = listOf("java.library.path", "org.lwjgl.system.SharedLibraryExtractPath")
