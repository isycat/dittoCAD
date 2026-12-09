package dittocad.ui

import com.isycat.editormodule.host.HostDialogs
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Path

/**
 * Where the editor module host asks which file to open and where to save dittoCAD's documents: dittoCAD's own picker,
 * drawn in the window ([FilePicker]), as its own Open and Save As asked before the host, never the system's dialogs.
 */
class PickerDialogs(private val picker: FilePicker) : HostDialogs {
    override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? =
        picker.ask(PickerRequest(title, PickerMode.OPEN, typesOf(patterns, description), start = directory?.let(::pathOf)))?.filePath

    override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = picker.ask(
        PickerRequest(
            title,
            PickerMode.SAVE,
            typesOf(patterns, description),
            name = suggested.name,
            start = suggested.parent?.let(::pathOf),
        ),
    )?.filePath

    override suspend fun chooseDirectory(title: String, directory: FilePath?): FilePath? =
        picker.ask(PickerRequest(title, PickerMode.FOLDER, start = directory?.let(::pathOf)))?.filePath

    private fun pathOf(file: FilePath): Path = Path.of(file.text)

    /** The host's patterns (`*.dittocad`) as one type of file the picker offers; none for any file (`*`). */
    private fun typesOf(patterns: List<String>, description: String): List<FileType> {
        val extensions = patterns.mapNotNull { it.removePrefix("*.").takeIf { extension -> extension != "*" && extension.isNotEmpty() } }
        return if (extensions.isEmpty()) emptyList() else listOf(FileType(description, extensions))
    }
}

/** The host's dialogs as [this] workspace asks: in its own picker where its files have one, else none of its own. */
fun Workspace.pickerDialogs(): HostDialogs? = (documentFiles as? DesktopFiles)?.picker?.let(::PickerDialogs)
