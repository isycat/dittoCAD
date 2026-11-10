package dittocad.ui

import com.isycat.compose.web.BrowserFiles

/**
 * Parts' files in the browser: opened through its file picker and saved as downloads, which the browser lets the user
 * keep. A page cannot find a file again by itself, so these files have no places.
 */
class BrowserDocumentFiles : DocumentFiles {
    override suspend fun pick(): OpenedFile? =
        BrowserFiles.pick(FileForm.OPENED.joinToString(",") { ".$it" }, multiple = false).firstOrNull()?.let { file ->
            OpenedFile(file.name.substringBeforeLast('.'), file.bytes.decodeToString(), place = null, FileForm.of(file.name))
        }

    override suspend fun pickText(title: String, kind: String, extensions: List<String>): PickedText? = BrowserFiles.pick(
        extensions.joinToString(",") {
            ".$it"
        },
        multiple = false,
    ).firstOrNull()?.let { PickedText(it.name, it.bytes.decodeToString()) }

    override suspend fun write(text: String, name: String, place: String?, form: FileForm): SavedFile {
        BrowserFiles.download("$name.${form.extension}", text.encodeToByteArray(), if (form == FileForm.PART) JSON else STEP)
        return SavedFile(name, place = null)
    }

    private companion object {
        const val JSON = "application/json"

        /** STEP's media type (ISO 10303-21's registration). */
        const val STEP = "model/step"
    }
}
