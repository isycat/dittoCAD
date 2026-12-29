package dittocad.desktop

import org.junit.platform.launcher.LauncherSession
import org.junit.platform.launcher.LauncherSessionListener
import java.io.File

/**
 * Gives each test JVM a temporary folder of its own, inside the one its task names, before any test class loads. The
 * desktop tests run in two JVMs at once, and LWJGL unpacks its native library into the temporary folder under one name:
 * one JVM crashed loading it while the other was writing it again. Skiko's library goes in that folder too.
 */
class OwnFolders : LauncherSessionListener {
    override fun launcherSessionOpened(session: LauncherSession) {
        val worker = System.getProperty("org.gradle.test.worker") ?: return
        val own = File(System.getProperty("java.io.tmpdir"), "jvm-$worker").apply { mkdirs() }
        System.setProperty("java.io.tmpdir", own.path)
        System.setProperty("org.lwjgl.system.SharedLibraryExtractPath", own.resolve("lwjgl").path)
        System.setProperty("skiko.data.path", own.resolve("skiko").path)
    }
}
