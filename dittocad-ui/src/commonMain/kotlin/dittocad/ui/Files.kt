package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import kotlinx.coroutines.channels.Channel

/** The extension a part's file has. */
const val PART_EXTENSION = "dittocad"

/** A part's file as read: its name without the extension, its text, and its place where the platform can find it again. */
class OpenedFile(val name: String, val text: String, val place: String?)

/** Where a part was saved: the file's name without the extension, and its place where the platform can find it again. */
class SavedFile(val name: String, val place: String?)

/** A file the user picked to read as text: its [name] with its extension, and what it holds. */
class PickedText(val name: String, val text: String)

/** Why a file could not be read or written, in words for the user. */
class FileFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The platform's own ways to open and save files: the desktop's dialogs, or the browser's picker and downloads. */
interface DocumentFiles {
    /** Asks for a part's file to open; null when the user cancels. */
    suspend fun pick(): OpenedFile?

    /** Writes [text] to [place], or where the user chooses when [place] is null, suggesting [name]; null when the user cancels. */
    suspend fun write(text: String, name: String, place: String?): SavedFile?

    /**
     * Asks, under [title], for a file of one of [extensions], described as [kind], to read as text: a theme to import;
     * null when the user cancels or the platform has no way to ask.
     */
    suspend fun pickText(title: String, kind: String, extensions: List<String>): PickedText? = null
}

/** Files the platform can find again by their place, as the desktop's are: recent files, and saving where a part came from. */
interface PlacedFiles : DocumentFiles {
    suspend fun read(place: String): OpenedFile
}

/** What a command asked of the files, done when the window gets to it. */
sealed interface FileRequest {
    data object Open : FileRequest

    data class OpenRecent(val place: String) : FileRequest

    /** Saves [session] where it came from, or where the user chooses when [ask] or it has no place; then closes its tab if [thenClose]. */
    data class Save(val session: Session, val ask: Boolean, val thenClose: Boolean = false) : FileRequest
}

/**
 * Opening and saving the [workspace]'s parts through the platform's [files], one request at a time, and the files
 * opened or saved lately, kept in [preferences] where the platform can find them again.
 */
class PartFiles(private val workspace: Workspace, private val files: DocumentFiles, private val preferences: Preferences) {
    private val requests = Channel<FileRequest>(Channel.UNLIMITED)

    /** The places of the files opened or saved lately, the latest first. */
    var recent: List<String> by mutableStateOf(
        if (files is PlacedFiles) preferences[RECENT]?.lines()?.filter(String::isNotBlank).orEmpty() else emptyList(),
    )
        private set

    /** Why the last request could not be done, until the user dismisses it. */
    var failure: String? by mutableStateOf(null)

    fun request(request: FileRequest) {
        requests.trySend(request)
    }

    /** Does what is requested, in order, for as long as the window that calls it shows. */
    suspend fun serve() {
        for (request in requests) perform(request)
    }

    suspend fun perform(request: FileRequest) {
        try {
            when (request) {
                FileRequest.Open -> files.pick()?.let(::show)
                is FileRequest.OpenRecent -> openRecent(request.place)
                is FileRequest.Save -> if (save(request.session, request.ask) &&
                    request.thenClose
                ) {
                    workspace.close(Tab.Part(request.session))
                }
            }
        } catch (failed: FileFailure) {
            failure = failed.message
        }
    }

    private suspend fun openRecent(place: String) {
        val placed = files as? PlacedFiles ?: return
        workspace.documents.firstOrNull { it.place == place }?.let { open -> return workspace.show(Tab.Part(open)) }
        try {
            show(placed.read(place))
        } catch (failed: FileFailure) {
            remember(place, keep = false)
            throw failed
        }
    }

    private suspend fun save(session: Session, ask: Boolean): Boolean {
        val place = session.place.takeUnless { ask || files !is PlacedFiles }
        val saved = files.write(DocumentFormat.encode(session.document), session.title, place) ?: return false
        session.markSaved(saved.name, saved.place)
        saved.place?.let(::remember)
        return true
    }

    private fun show(file: OpenedFile) {
        val document = try {
            DocumentFormat.decode(file.text)
        } catch (unreadable: IllegalArgumentException) {
            throw FileFailure("${file.name} is not a document dittoCAD can read: ${unreadable.message}", unreadable)
        }
        val session = Session(document, file.name, file.place, workspace.evaluations)
        // A document of several parts opens as a whole; one of a single part opens in that part.
        if (session.document.parts.size > 1) session.view.enterPart(null)
        workspace.open(session)
        file.place?.let(::remember)
    }

    private fun remember(place: String, keep: Boolean = true) {
        recent = ((if (keep) listOf(place) else emptyList()) + recent.filterNot { it == place }).take(RECENT_FILES)
        preferences[RECENT] = recent.joinToString("\n").ifEmpty { null }
    }

    private companion object {
        const val RECENT = "files.recent"
        const val RECENT_FILES = 10
    }
}
