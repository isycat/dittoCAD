package dittocad.desktop

import toolkit.shell.Registry
import toolkit.shell.RegistryValue
import java.io.File
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The registry names a document icon and a thumbnailer that stand, whatever an earlier dittoCAD or a check left in it. */
class ShellFilesTest {
    private val old = "\"C:\\Users\\u\\AppData\\Local\\ditto\\icons\\dittoCAD-doc.ico\",0"
    private val icon = File("own/dittoCAD-doc.ico")
    private val right = "\"${icon.absolutePath}\",0"
    private val thumbnailer = "CLSID\\${WindowsFileOpeners.THUMBNAIL_CLSID}\\InprocServer32"
    private val classes = listOf("Isycat.dittoCAD.Document", "Isycat.dittoCAD.Step", "Isycat.dittoCAD.Stepx") +
        listOf("dittocad", "step", "stp", "stepx").map { "dittoCAD.$it" }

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
        for (standing in listOf(emptySet(), setOf("C:\\Users\\u\\AppData\\Local\\ditto\\icons\\dittoCAD-doc.ico"))) {
            val registry = Kept(classes.associate { "$it\\DefaultIcon" to old }.toMutableMap())
            assertTrue(putRight(registry, standing))
            assertEquals(classes.associate { "$it\\DefaultIcon" to right }, registry.values)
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
    fun aRunWithAHomeOfItsOwnLeavesTheUsersRegistryAndFilesAlone() {
        assertTrue(ShellFiles.isPersons("C:\\Users\\u", "c:\\users\\U\\", null))
        assertFalse(ShellFiles.isPersons("D:\\checks\\home", "C:\\Users\\u", null))
        assertFalse(ShellFiles.isPersons("C:\\Users\\u", "C:\\Users\\u", Path.of("D:/checks/home")))
        assertFalse(ShellFiles.isPersons("/home/u", null, null))
    }
}
