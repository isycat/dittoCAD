package dittocad.desktop

import toolkit.shell.Launcher
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The portable exe (tools/deploy/Portable.cs) runs the app's Java in its own process, so it names itself as the toolkit's
 * launchers do: the launcher (`jpackage.app-path`) and the single file (`TOOLKIT_SINGLE_FILE`). Unnamed, the toolkit
 * started a window check again on its private desktop by the exe with Java's options as the app's arguments, and the
 * check hung with no GPU context (dev 0bb4786b7's portable check, 2026-12-10).
 */
class PortableLauncherTest {
    private val launcher = File("..").canonicalFile.resolve("tools/deploy/Portable.cs").readText()

    @Test
    fun thePortableExeNamesItselfAsTheToolkitsLaunchersDo() {
        assertTrue("argv.Add(\"-Djpackage.app-path=\" + exe);" in launcher, "Portable.cs names no launcher (jpackage.app-path)")
        assertTrue(
            "Environment.SetEnvironmentVariable(\"TOOLKIT_SINGLE_FILE\", exe);" in launcher,
            "Portable.cs names no single file (TOOLKIT_SINGLE_FILE)",
        )
        // Named so, the toolkit takes the exe for the single file the app runs in, as Windows' taskbar does.
        val exe = """C:\Users\someone\dittoCAD\dittoCAD.exe"""
        assertEquals(exe, Launcher.singleFileOf(exe, exe, "Windows 11"))
    }
}
