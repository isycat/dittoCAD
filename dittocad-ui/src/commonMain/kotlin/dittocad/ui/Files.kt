package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.code.kotlin.KotlinScripts
import dittocad.exchange.step.StepException
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.StepDocuments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/** The extension a part's file has. */
const val PART_EXTENSION = "dittocad"

/**
 * The forms a part's file takes: dittoCAD's own document; a plain STEP file, geometry and names, which any CAD system
 * opens; or a STEP file with the document embedded, which dittoCAD opens as the document and any other system as STEP.
 */
enum class FileForm(val extension: String, val kind: String) {
    PART(PART_EXTENSION, "dittoCAD parts"),
    STEP("step", "STEP files"),
    STEPX("stepx", "STEP files with the dittoCAD document"),
    ;

    companion object {
        private const val STP = "stp"

        /** The extensions a file to open may have: every form's, and STEP's shorter spelling. */
        val OPENED: List<String> = entries.map { it.extension } + STP

        /** The form a file named [name] is in, by its extension; a part's when it has none dittoCAD knows. */
        fun of(name: String): FileForm = when (name.substringAfterLast('.', "").lowercase()) {
            STEP.extension, STP -> STEP
            STEPX.extension -> STEPX
            else -> PART
        }
    }
}

/**
 * A part's file as read: its name without the extension, its text, its place where the platform can find it again, and
 * the [form] it is in.
 */
class OpenedFile(val name: String, val text: String, val place: String?, val form: FileForm = FileForm.PART)

/** Where a part was saved: the file's name without the extension, and its place where the platform can find it again. */
class SavedFile(val name: String, val place: String?)

/** A file the user picked to read as text: its [name] with its extension, and what it holds. */
class PickedText(val name: String, val text: String)

/** Why a file could not be read or written, in words for the user. */
class FileFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The platform's own ways to open and save files: the desktop's dialogs, or the browser's picker and downloads. */
interface DocumentFiles {
    /** Asks for a part's file to open, in any [FileForm]; null when the user cancels. */
    suspend fun pick(): OpenedFile?

    /**
     * Writes [text], a file in [form], to [place], or where the user chooses when [place] is null, suggesting [name]; null
     * when the user cancels.
     */
    suspend fun write(text: String, name: String, place: String?, form: FileForm = FileForm.PART): SavedFile?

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

    /**
     * Saves [session] where it came from, or where the user chooses when [ask] or it has no place; then closes its tab if
     * [thenClose]. It is saved in [form], or where that is null in the form of the file it came from. A plain STEP file
     * cannot hold the document, so saving one leaves the part as it was: still to be saved where it can be.
     */
    data class Save(val session: Session, val ask: Boolean, val thenClose: Boolean = false, val form: FileForm? = null) : FileRequest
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
                FileRequest.Open -> files.pick()?.let { show(it) }
                is FileRequest.OpenRecent -> openRecent(request.place)
                is FileRequest.Save -> if (save(request.session, request.ask, request.form) &&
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

    private suspend fun save(session: Session, ask: Boolean, form: FileForm?): Boolean {
        val from = session.place?.let(FileForm::of) ?: FileForm.PART
        val writing = form ?: from
        val place = session.place.takeUnless { ask || files !is PlacedFiles || writing != from }
        val text = when (writing) {
            FileForm.PART -> DocumentFormat.encode(session.document)
            FileForm.STEP, FileForm.STEPX -> stepOf(session.document, session.title, embed = writing == FileForm.STEPX)
        }
        val saved = files.write(text, session.title, place, writing) ?: return false
        // A plain STEP file holds the geometry alone: the part is no more saved than it was, and keeps its own file.
        if (writing == FileForm.STEP) return true
        session.markSaved(saved.name, saved.place)
        saved.place?.let(::remember)
        return true
    }

    /** [document] as a STEP file, evaluated afresh away from the window, so the file is the document as it now stands. */
    private suspend fun stepOf(document: Document, title: String, embed: Boolean): String = withContext(Dispatchers.Default) {
        try {
            StepDocuments.write(document, title, Evaluator(scripts = KotlinScripts()), Clock.System.now().toString(), embed)
        } catch (unwritable: StepException) {
            throw FileFailure("$title could not be written as STEP: ${unwritable.message}", unwritable)
        }
    }

    private suspend fun show(file: OpenedFile) {
        val (document, place) = when (file.form) {
            FileForm.PART -> try {
                DocumentFormat.decode(file.text) to file.place
            } catch (unreadable: IllegalArgumentException) {
                throw FileFailure("${file.name} is not a document dittoCAD can read: ${unreadable.message}", unreadable)
            }
            FileForm.STEP, FileForm.STEPX -> {
                val opened = withContext(Dispatchers.Default) { readStep(file) }
                failure = opened.notice
                // Only a document read whole from its file is saved back there; geometry alone is saved where the user says.
                opened.document to file.place?.takeIf { opened.embedded }
            }
        }
        val session = Session(document, file.name, place, workspace.evaluations)
        // A document of several parts opens as a whole; one of a single part opens in that part.
        if (session.document.parts.size > 1) session.view.enterPart(null)
        workspace.open(session)
        file.place?.let(::remember)
    }

    private fun readStep(file: OpenedFile): OpenedStep = try {
        StepDocuments.read(file.text, "${file.name}.${file.form.extension}")
    } catch (unreadable: StepException) {
        throw FileFailure("${file.name} could not be read as STEP: ${unreadable.message}", unreadable)
    } catch (unreadable: IllegalArgumentException) {
        throw FileFailure("${file.name} holds a dittoCAD document dittoCAD cannot read: ${unreadable.message}", unreadable)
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
