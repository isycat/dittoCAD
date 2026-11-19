package dittocad.desktop

import dittocad.ui.FileOpeners
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * dittoCAD ties its files to the exe the user starts it by, never to the build that exe starts, which the next install
 * replaces; and it offers its documents and every STEP file.
 */
class FileOpeningTest {
    private val launcher = "D:\\w\\dittoCAD-dist\\dittoCAD.exe"
    private val image = "D:\\w\\dittoCAD-dist\\images\\b42\\dittoCAD.exe"

    private val jdk = "C:\\Program Files\\Java\\jdk-25\\bin\\java.exe"
    private val unpacked = "C:\\Users\\u\\AppData\\Local\\dittoCAD\\builds\\b42\\runtime\\bin\\javaw.exe"
    private val temp = "C:\\Users\\u\\AppData\\Local\\Temp\\dittoCAD-1234\\dittoCAD.exe"
    private val machine = mapOf("TEMP" to "C:\\Users\\u\\AppData\\Local\\Temp", "LOCALAPPDATA" to "C:\\Users\\u\\AppData\\Local")

    private fun exe(properties: Map<String, String>, environment: Map<String, String>, process: String? = null) =
        runningExe(properties::get, (machine + environment)::get, { process }) { true }

    @Test
    fun theInstalledLauncherComesBeforeTheImageItStarts() {
        assertEquals(launcher, exe(mapOf("jpackage.app-path" to image), mapOf(LAUNCHER_ENVIRONMENT to launcher))?.file?.path)
        assertEquals(launcher, exe(mapOf("jpackage.app-path" to image, PORTABLE_PROPERTY to launcher), emptyMap())?.file?.path)
        assertEquals(image, exe(mapOf("jpackage.app-path" to image), emptyMap())?.file?.path, "the image alone where nothing launched it")
        assertNull(runningExe({ null }, { null }, { null }) { true }, "started from Gradle: no exe")
        assertEquals(
            image,
            runningExe(mapOf("jpackage.app-path" to image)::get, mapOf(LAUNCHER_ENVIRONMENT to launcher)::get, { null }) {
                it.path == image
            }?.file?.path,
            "a launcher that is gone is passed over",
        )
    }

    @Test
    fun theLaunchersWordComesFirst() {
        assertEquals(
            RunningExe(File(launcher), LAUNCHER_ENVIRONMENT),
            exe(emptyMap(), mapOf(LAUNCHER_ENVIRONMENT to launcher), process = image),
        )
    }

    @Test
    fun withoutTheLauncherTheProcessFindsItsOwnExe() {
        assertEquals(RunningExe(File(launcher), "this process"), exe(mapOf("jpackage.app-path" to image), emptyMap(), launcher))
    }

    @Test
    fun aJavaExeOrATemporaryFolderFallsBackToThePackedExe() {
        listOf(jdk, unpacked, temp, "/usr/lib/jvm/bin/java").forEach { process ->
            assertEquals(
                RunningExe(File(launcher), PORTABLE_PROPERTY),
                exe(mapOf(PORTABLE_PROPERTY to launcher, "jpackage.app-path" to image), emptyMap(), process),
                process,
            )
        }
        assertNull(exe(emptyMap(), emptyMap(), jdk), "a bare JVM names no exe")
        assertEquals(
            "jpackage.app-path",
            exe(mapOf(PORTABLE_PROPERTY to temp, "jpackage.app-path" to image), emptyMap(), unpacked)?.source,
            "a packed exe in a temporary folder is passed over too",
        )
    }

    @Test
    fun itOffersItsDocumentsAndEveryStepFile() {
        assertTrue(FileOpeners.EXTENSIONS.containsAll(listOf("dittocad", "step", "stp", "stepx")), "${FileOpeners.EXTENSIONS}")
    }
}
