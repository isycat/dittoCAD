package dittocad.desktop

import dittocad.art.DOC_ICON_ICO
import toolkit.shell.Registry
import toolkit.shell.RegistryValue
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The registry names a document icon and a thumbnailer that stand, whatever an earlier dittoCAD or a check left in it. */
class ShellFilesTest {
    private val oldIcon = "C:\\Users\\USER\\AppData\\Local\\ditto\\icons\\dittoCAD-doc.ico"
    private val old = "\"$oldIcon\",0"
    private val icon = File("own/dittoCAD-doc.ico")
    private val right = "\"${icon.absolutePath}\",0"
    private val thumbnailer = "CLSID\\${WindowsFileOpeners.THUMBNAIL_CLSID}\\InprocServer32"

    /** Each class as it was found in a user's registry: today's with quotes round the path, the earlier ones without. */
    private val found = listOf("Isycat.dittoCAD.Document", "Isycat.dittoCAD.Step", "Isycat.dittoCAD.Stepx")
        .associate { "$it\\DefaultIcon" to old } +
        listOf("dittocad", "step", "stp", "stepx").associate { "dittoCAD.$it\\DefaultIcon" to "$oldIcon,0" }

    private class Kept(val values: MutableMap<String, String>, private val writes: Boolean = true) : Registry {
        var written = 0

        override fun read(key: String, name: String?): String? = values[key]

        override fun write(values: List<RegistryValue>) {
            written++
            if (writes) values.forEach { this.values[it.key] = it.data }
        }

        override fun chosen(extension: String): String? = null
    }

    private fun putRight(registry: Registry, standing: Set<String> = emptySet()) =
        ShellFiles(registry, { File("own", it) }, { it in standing || it.startsWith(File("own").absolutePath) }).putRight()

    @Test
    fun everyClassNamesTheIconInTheAppsOwnFolderWhetherTheOldOneStandsOrIsGone() {
        for (standing in listOf(emptySet(), setOf(oldIcon))) {
            val registry = Kept(found.toMutableMap())
            assertTrue(putRight(registry, standing))
            assertEquals(found.mapValues { right }, registry.values.toMap())
            assertTrue(putRight(registry, standing))
            assertEquals(1, registry.written, "nothing is written again once it is right")
        }
    }

    @Test
    fun anIconNamedByAVariableOrInAHomeThatIsGoneIsPutRightToo() {
        val registry = Kept(
            mutableMapOf(
                "Isycat.dittoCAD.Document\\DefaultIcon" to "%LOCALAPPDATA%\\ditto\\icons\\dittoCAD-doc.ico,0",
                "Isycat.dittoCAD.Step\\DefaultIcon" to "\"D:\\checks\\home\\.dittocad\\shell\\dittoCAD-doc.ico\",0",
                thumbnailer to "D:\\checks\\home\\.dittocad\\shell\\toolkit-thumbnailer.dll",
            ),
        )
        assertTrue(putRight(registry))
        assertEquals(right, registry.values["Isycat.dittoCAD.Document\\DefaultIcon"])
        assertEquals(right, registry.values["Isycat.dittoCAD.Step\\DefaultIcon"])
        assertEquals(File("own/toolkit-thumbnailer.dll").absolutePath, registry.values[thumbnailer])
    }

    @Test
    fun whatNamesAnotherFileThatStandsOrIsNotDittoCadsStays() {
        val shared = "C:\\Users\\u\\.ditto\\shell\\toolkit-thumbnailer.dll"
        val before = mapOf("Isycat.dittoCAD.Step\\DefaultIcon" to "\"C:\\other\\other.exe\",0", thumbnailer to shared)
        val registry = Kept(before.toMutableMap())
        assertTrue(putRight(registry, setOf(shared)))
        assertEquals(before, registry.values.toMap())
        assertEquals(0, registry.written)
    }

    @Test
    fun theOldFilesMayNotGoWhileTheRegistryStillNamesThem() {
        val refusing = Kept(mutableMapOf("dittoCAD.step\\DefaultIcon" to old), writes = false)
        assertFalse(putRight(refusing))
        val registry = Kept(mutableMapOf("dittoCAD.step\\DefaultIcon" to old))
        assertFalse(ShellFiles(registry, { null }, { false }).putRight(), "no icon to name instead")
        assertEquals(old, registry.values.values.single())
    }

    @Test
    fun theOldIconGoesOnlyWhereTheRegistryIsRightNeverWhereTheWriteFailedOrWasSkipped() {
        val local = Files.createTempDirectory("shell-files")
        val file = local.resolve("ditto/icons").createDirectories().resolve(DOC_ICON_ICO).apply { writeText("x") }
        try {
            val lost = Kept(found.toMutableMap(), writes = false)
            AppDataLeftovers.clear(local) { putRight(lost, setOf(oldIcon)) }
            assertTrue(file.exists(), "a write that did not hold")
            AppDataLeftovers.clear(local) { error("reg import failed") }
            assertTrue(file.exists(), "a write that failed")
            AppDataLeftovers.clear(local) { putRight(Kept(mutableMapOf()), setOf(oldIcon)) }
            assertTrue(file.exists(), "a registry that reads as empty")
            AppDataLeftovers.clear(local) { false }
            assertTrue(file.exists(), "a run with a home of its own")
            val registry = Kept(found.toMutableMap())
            AppDataLeftovers.clear(local) { putRight(registry, setOf(oldIcon)) }
            assertFalse(file.exists())
            assertEquals(found.mapValues { right }, registry.values.toMap())
        } finally {
            local.toFile().deleteRecursively()
        }
    }

    @Test
    fun aRunWithAHomeOfItsOwnLeavesTheUsersRegistryAndFilesAlone() {
        assertTrue(ShellFiles.isPersons("C:\\Users\\u", "c:\\users\\U\\", null))
        assertFalse(ShellFiles.isPersons("D:\\checks\\home", "C:\\Users\\u", null))
        assertFalse(ShellFiles.isPersons("C:\\Users\\u", "C:\\Users\\u", Path.of("D:/checks/home")))
        assertFalse(ShellFiles.isPersons("/home/u", null, null))
    }
}
