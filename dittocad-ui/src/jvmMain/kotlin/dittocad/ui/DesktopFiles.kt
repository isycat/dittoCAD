package dittocad.ui

import com.isycat.compose.ui.FileTypeFilter
import com.isycat.compose.ui.NativeFileDialogs
import dittocad.exchange.fileText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Window
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Parts' files on the desktop: opened and saved through the platform's own dialogs, modal to the window [owner] gives,
 * each file's place its path, and every write made whole beside the file before it replaces it.
 */
class DesktopFiles(private val owner: () -> Window?) : PlacedFiles {
    override suspend fun pick(): OpenedFile? =
        NativeFileDialogs.openFiles(owner(), "Open part", filters = listOf(OPENED)).firstOrNull()?.let { read(it.path) }

    override suspend fun pickText(title: String, kind: String, extensions: List<String>): PickedText? {
        val file =
            NativeFileDialogs.openFiles(owner(), title, filters = listOf(FileTypeFilter(kind, extensions))).firstOrNull() ?: return null
        return withContext(Dispatchers.IO) {
            try {
                PickedText(file.name, fileText(file.readBytes()))
            } catch (failed: IOException) {
                throw FileFailure("${file.path} could not be read: ${failed.message}", failed)
            }
        }
    }

    override suspend fun read(place: String): OpenedFile = withContext(Dispatchers.IO) {
        val file = File(place)
        if (!file.isFile) throw FileFailure("${file.path} is not there any more")
        try {
            OpenedFile(file.nameWithoutExtension, fileText(file.readBytes()), file.path, FileForm.of(file.name))
        } catch (failed: IOException) {
            throw FileFailure("${file.path} could not be read: ${failed.message}", failed)
        }
    }

    override suspend fun choose(name: String, forms: List<FileForm>): String? {
        val (first, others) = forms.first() to forms.drop(1)
        return NativeFileDialogs.saveFile(
            owner(),
            "Save as",
            fileName = "$name.${first.extension}",
            filter = FileTypeFilter(first.kind, first.extension),
            alsoAs = others.map { FileTypeFilter(it.kind, it.extension) },
        )?.path
    }

    override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? {
        val file = place?.let(::File)
            ?: NativeFileDialogs.saveFile(
                owner(),
                "Save as ${form.kind}",
                fileName = "$name.${form.extension}",
                filter = FileTypeFilter(form.kind, form.extension),
            )
            ?: return null
        withContext(Dispatchers.IO) {
            try {
                val writing = File(file.path + ".writing")
                writing.writeBytes(bytes)
                Files.move(writing.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (failed: IOException) {
                throw FileFailure("${file.path} could not be written: ${failed.message}", failed)
            }
        }
        return SavedFile(file.nameWithoutExtension, file.path)
    }

    private companion object {
        val OPENED = FileTypeFilter("dittoCAD parts, STEP and DXF files", FileForm.OPENED)
    }
}
