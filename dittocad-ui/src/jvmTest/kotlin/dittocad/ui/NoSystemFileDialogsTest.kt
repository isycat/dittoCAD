package dittocad.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * dittoCAD asks for files and folders in its own window alone (FileQuestions): no system file dialog, AWT's, Swing's,
 * Windows' or a native library's, is used by any of its modules. The browser's app is apart: a page cannot read the
 * disk, and its file input is the only way a browser lets a person hand it a file.
 */
class NoSystemFileDialogsTest {
    @Test
    fun noModuleUsesASystemFileDialog() {
        val sources = File("..").listFiles { file -> file.isDirectory && file.name.startsWith("dittocad-") }.orEmpty()
            .map { File(it, "src") }.filter { it.isDirectory }
            .flatMap { src ->
                src.listFiles { dir ->
                    dir.isDirectory && !dir.name.startsWith("wasmJs") && "Test" !in dir.name &&
                        dir.name != "test"
                }.orEmpty().toList()
            }
        val found = sources.flatMap { set -> set.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
            .flatMap { file -> file.readLines().filter { DIALOG.containsMatchIn(it) }.map { "${file.name}: ${it.trim()}" } }
        assertEquals(emptyList(), found, "system file dialogs in dittoCAD's sources")
        assertEquals(true, sources.any { it.path.replace('\\', '/').endsWith("dittocad-ui/src/jvmMain") }, "the sources are found")
    }

    private companion object {
        val DIALOG =
            Regex(
                """JFileChooser|java\.awt\.FileDialog|\bFileDialog\(|NativeFileDialogs?\b|WindowsFileDialog|IFileOpenDialog|""" +
                    """IFileSaveDialog|lwjgl\.util\.nfd|NFD_|showOpenFilePicker|showSaveFilePicker|showDirectoryPicker""",
            )
    }
}
