package dittocad.ui

import com.isycat.compose.web.BrowserFiles
import dittocad.exchange.fileText

/**
 * Parts' files in the browser: opened through its file picker and saved as downloads, which the browser lets the user
 * keep. A page cannot find a file again by itself, so these files have no places.
 */
class BrowserDocumentFiles : DocumentFiles {
    override suspend fun pick(): OpenedFile? =
        BrowserFiles.pick(FileForm.OPENED.joinToString(",") { ".$it" }, multiple = false).firstOrNull()?.let { file ->
            OpenedFile(file.name.substringBeforeLast('.'), fileText(file.bytes), place = null, FileForm.of(file.name))
        }

    override suspend fun pickText(title: String, kind: String, extensions: List<String>): PickedText? = BrowserFiles.pick(
        extensions.joinToString(",") {
            ".$it"
        },
        multiple = false,
    ).firstOrNull()?.let { PickedText(it.name, fileText(it.bytes)) }

    override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile {
        BrowserFiles.download("$name.${form.extension}", bytes, form.media)
        return SavedFile(name, place = null)
    }
}
