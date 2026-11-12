@file:OptIn(ExperimentalWasmJsInterop::class)

package dittocad.ui

import com.isycat.compose.web.BrowserFiles
import com.isycat.compose.web.BrowserHttp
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

    override suspend fun fetch(url: String): OpenedFile {
        val name = LoadLink.fileNameOf(url)
        val bytes = try {
            BrowserHttp.get(url)
        } catch (failed: JsException) {
            // The browser tells a page nothing more of a refused fetch: no answer, no address, or no CORS for this site.
            throw FileFailure(
                "$name could not be fetched from $url: ${failed.message ?: "no answer"}. The server may be down, the address " +
                    "wrong, or the server may not allow this site to fetch it (CORS).",
                failed,
            )
        }
        return OpenedFile(name.substringBeforeLast('.'), fileText(bytes), place = null, FileForm.of(name))
    }

    override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile {
        BrowserFiles.download("$name.${form.extension}", bytes, form.media)
        return SavedFile(name, place = null)
    }
}
