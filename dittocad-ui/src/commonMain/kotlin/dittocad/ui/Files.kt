package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dittocad.exchange.archive.ArchiveException
import dittocad.exchange.fileText
import dittocad.exchange.sheet.SheetDxf
import dittocad.exchange.sheet.SheetPdf
import dittocad.exchange.sheet.SheetSvg
import dittocad.exchange.step.StepException
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.DrawingId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProjectFolder
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.MeshFile
import dittocad.model.exchange.MeshFiles
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.MeshSettings
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.ReadSketch
import dittocad.model.exchange.SketchDxf
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * Where a save goes, [place], in the [form] its extension says; a .step or .stp the document is carried in where the
 * user chose STEP with the dittoCAD document for it ([withDocument]), as a .stepx always carries it.
 */
class SaveChoice(val place: String, val withDocument: Boolean = false) {
    val form: FileForm get() = FileForm.of(place)
}

/** The extension a part's file has. */
const val PART_EXTENSION = "dittocad"

/**
 * The forms a part's file takes: dittoCAD's own document; a plain STEP file, geometry and names, which any CAD system
 * opens; a STEP file with the document embedded, which dittoCAD opens as the document and any other system as STEP;
 * for printing, the volumes meshed as STL, 3MF or OBJ, which dittoCAD writes and does not open; or a sketch as a DXF drawing,
 * which opens as a part of that one sketch. Each has its [media] type.
 */
enum class FileForm(val extension: String, val kind: String, val media: String, val opens: Boolean = true, val binary: Boolean = false) {
    PART(PART_EXTENSION, "dittoCAD parts", "application/json"),
    STEP("step", "STEP files", "model/step"),
    STEPX("stepx", "STEP files with the dittoCAD document", "model/step"),
    STL("stl", "STL meshes", "model/stl", opens = false),
    THREE_MF("3mf", "3MF packages", "model/3mf", opens = false),
    OBJ("obj", "OBJ meshes", "model/obj", opens = false),
    DXF("dxf", "DXF drawings", "image/vnd.dxf"),
    F3D("f3d", "Fusion 360 archives", "application/octet-stream", binary = true),
    PDF("pdf", "PDF documents", "application/pdf", opens = false),
    SVG("svg", "SVG pictures", "image/svg+xml", opens = false),

    /** A document written as a folder for version control (report 515), opened by the document's own file at its top. */
    FOLDER(ProjectFolder.EXTENSION, "dittoCAD documents in folders", "application/json"),
    ;

    companion object {
        private const val STP = "stp"

        /** The extensions a file to open may have: every form's that dittoCAD opens, and STEP's shorter spelling. */
        val OPENED: List<String> = entries.filter { it.opens }.map { it.extension } + STP

        /** The form a file named [name] is in, by its extension; a part's when it has none dittoCAD knows. */
        fun of(name: String): FileForm = name.substringAfterLast('.', "").lowercase().let { extension ->
            if (extension == STP) STEP else entries.firstOrNull { it.extension == extension } ?: PART
        }
    }
}

/**
 * A part's file as read: its name without the extension, its text, its place where the platform can find it again, and
 * the [form] it is in.
 */
class OpenedFile(val name: String, val text: String, val place: String?, val form: FileForm = FileForm.PART, val bytes: ByteArray? = null) {
    companion object {
        /** The file [bytes] are, named [name] with its extension: a binary form's kept as bytes, any other's as its text. */
        fun of(name: String, bytes: ByteArray, place: String?): OpenedFile {
            val form = FileForm.of(name)
            val base = name.substringBeforeLast('.')
            return if (form.binary) OpenedFile(base, "", place, form, bytes) else OpenedFile(base, fileText(bytes), place, form)
        }
    }
}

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
     * Writes [bytes], a file in [form], to [place], or where the user chooses when [place] is null, suggesting [name]; null
     * when the user cancels.
     */
    suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm = FileForm.PART): SavedFile?

    /**
     * Asks, under [title], for a file of one of [extensions], described as [kind], to read as text: a theme to import;
     * null when the user cancels or the platform has no way to ask.
     */
    suspend fun pickText(title: String, kind: String, extensions: List<String>): PickedText? = null

    /** The file at the web address [url], to open as a part's file; fails with why where it cannot be fetched. */
    suspend fun fetch(url: String): OpenedFile = throw FileFailure("dittoCAD here cannot open files from web addresses")

    /** Whether the platform's file picker, drawn in the window, is open now. */
    val picking: Boolean get() = false

    /** Does [action] in the open file picker; nothing where none is open. */
    fun pickerAction(action: PickerAction) = Unit

    /** The file picker over the window while it asks; nothing where the platform asks in its own way, as a browser does. */
    @Composable
    fun Picker() = Unit
}

/** Files the platform can find again by their place, as the desktop's are: recent files, and saving where a part came from. */
interface PlacedFiles : DocumentFiles {
    suspend fun read(place: String): OpenedFile

    /**
     * The place of each of the files at [places] each time it is written, a burst of writes said once, for as long as it
     * is collected; nothing where the platform cannot watch files.
     */
    fun changes(places: Set<String>): Flow<String> = emptyFlow()

    /**
     * Asks where to save [name], as one of [forms], the first suggested, the user choosing among them as a save dialog's
     * "Save as type" does; the place chosen, its form read from its extension, or null when the user cancels.
     */
    suspend fun choose(name: String, forms: List<FileForm>): SaveChoice?

    /** Asks, under [title], for a folder to write several files in; its place, or null when the user cancels. */
    suspend fun chooseFolder(title: String): String?

    /** The place of a file named [name], in [form], in the folder at [folder]. */
    fun placeIn(folder: String, name: String, form: FileForm): String

    /**
     * The files of the document folder whose own file is at [place], each by its place in the folder as
     * [ProjectFolder.read] takes them: the folder's own files, never what lies beside them.
     */
    suspend fun readFolder(place: String): Map<String, String> = throw FileFailure("dittoCAD here cannot read folders")

    /**
     * Writes [files], each by its place in the folder, into the folder [place] heads, each made whole beside itself before
     * it replaces it, and takes away the folder's own files they no longer hold ([ProjectFolder.stale]).
     */
    suspend fun writeFolder(place: String, files: Map<String, String>): Unit = throw FileFailure("dittoCAD here cannot write folders")
}

/** [name] as a file may be called on any system: what Windows, macOS and Linux refuse in a name made a dash. */
fun fileNameOf(name: String): String = name.replace(UNNAMEABLE, "-").trim().trimEnd('.').ifEmpty { "-" }

// What no file's name may hold on one system or another.
private val UNNAMEABLE = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]")

/** What a command asked of the files, done when the window gets to it. */
sealed interface FileRequest {
    /** Whether it opens a file: one at a time, never while another is being opened. */
    val opens: Boolean get() = this is Open || this is OpenRecent || this is OpenAt

    data object Open : FileRequest

    data class OpenRecent(val place: String) : FileRequest

    /** The file at the web address [url], as a link to the app with `#load=` asks (see [LoadLink]). */
    data class OpenFrom(val url: String) : FileRequest

    /** The file at [place], as the system names it to open when the user double-clicks it. */
    data class OpenAt(val place: String) : FileRequest

    /**
     * Saves [session] where it came from, or where the user chooses when [ask] or it has no place; then closes its tab if
     * [thenClose]. It is saved in [form], or where that is null in the form of the file it came from. A plain STEP file
     * or a mesh cannot hold the document, so saving one leaves the part as it was: still to be saved where it can be. A
     * STEP file [withDocument] carries the document as a .stepx does, an export the user chose to share it in.
     */
    data class Save(
        val session: Session,
        val ask: Boolean,
        val thenClose: Boolean = false,
        val form: FileForm? = null,
        val withDocument: Boolean = false,
    ) : FileRequest

    /** A DXF drawing the user picks, its curves added to [session]'s sketch [sketch]. */
    data class ImportSketch(val session: Session, val sketch: FeatureId) : FileRequest

    /**
     * A dittoCAD document or STEP file, the one at [at] or else one the user picks, its parts imported into [session] kept
     * linked to it (report 516).
     */
    data class ImportDocument(val session: Session, val at: String? = null) : FileRequest

    /**
     * [session]'s parts imported from other files made again as those files now make them, from [file] alone where it is
     * given (report 516). Where the platform cannot read a file again by itself, as the browser cannot, each is picked
     * again by the user where [asked], as Refresh imports asks, and otherwise said to need it.
     */
    data class RefreshImports(val session: Session, val file: String? = null, val asked: Boolean = false) : FileRequest

    /**
     * The file [session]'s parts imported from [file] came from, found where it is now, at [at] or else where the user
     * picks it, and linked there.
     */
    data class FindImport(val session: Session, val file: String, val at: String? = null) : FileRequest

    /** [session]'s sketch [sketch], as solved, saved as a DXF drawing where the user chooses. */
    data class ExportSketch(val session: Session, val sketch: FeatureId) : FileRequest

    /** [session]'s drawing [drawing], as last made, written as [form], PDF, DXF or SVG, where the user chooses. */
    data class ExportDrawing(val session: Session, val drawing: DrawingId, val form: FileForm) : FileRequest

    /**
     * [session]'s volumes, those of [parts] or of every part where null, meshed in [form] as the mesh export settings
     * say: one file where the user chooses, or a file each in the folder they choose.
     */
    data class ExportMesh(val session: Session, val form: MeshForm, val parts: Set<PartId>? = null) : FileRequest

    /** [session]'s volumes, those of [parts] or of every part where null, meshed in one file and opened in [slicer]. */
    data class SendToSlicer(val session: Session, val slicer: Slicer, val parts: Set<PartId>? = null) : FileRequest
}

/** What a file a document imports from needs where the platform cannot read it again by itself, as the browser cannot. */
const val PICK_AGAIN = "is read here only when it is picked: find the file to refresh from it"

/** The forms of the files a document imports parts from kept linked: dittoCAD documents and STEP files. */
private val IMPORTED = setOf(FileForm.PART, FileForm.STEP, FileForm.STEPX, FileForm.FOLDER)

/** The name of the folder the file at [place] lies in, as a document saved as a folder is called. */
internal fun folderNameOf(place: String): String = place.split('/', '\\').dropLast(1).lastOrNull { it.isNotEmpty() } ?: place

/** What the document's own file is called in a folder saved by dittoCAD, its extension added. */
private val ROOT_NAME = ProjectFolder.ROOT.substringBeforeLast('.')

/** The forms a document is saved in, the whole of it kept: dittoCAD's own, and STEP with the document inside. */
private val DOCUMENTS = listOf(FileForm.PART, FileForm.STEPX)

// What Save as offers: the document's own forms, and STEP, geometry and names alone or carrying the document.
private val SAVED_AS = DOCUMENTS + FileForm.STEP

/**
 * Opening and saving the [workspace]'s parts through the platform's [files], one request at a time, and the files
 * opened or saved lately, kept in [preferences] where the platform can find them again.
 */
class PartFiles(private val workspace: Workspace, private val files: DocumentFiles, private val preferences: Preferences) {
    private val requests = Channel<FileRequest>(Channel.UNLIMITED)

    /** Whether documents can be saved as folders here: where the platform finds files again by their place. */
    val writesFolders: Boolean get() = files is PlacedFiles

    /** The places of the files opened or saved lately, the latest first. */
    var recent: List<String> by mutableStateOf(
        if (files is PlacedFiles) preferences[RECENT]?.lines()?.filter(String::isNotBlank).orEmpty() else emptyList(),
    )
        private set

    /** Why a request could not be done, as the tab in front tells it, until the user dismisses it. */
    val failure: String? get() = workspace.notices.of(workspace.shown)?.takeIf { it.failed }?.text

    /**
     * Whether a file is being opened, from the moment it is asked for until its tab opens. While one is, asking to open
     * another does nothing: a slow file is never opened twice.
     */
    var opening: Boolean by mutableStateOf(false)
        private set

    /**
     * Why each file that open documents import parts from could not be read when last refreshed, by its place: said on
     * each part from it until it is read again.
     */
    var unreadable: Map<String, String> by mutableStateOf(emptyMap())
        private set

    /** The name of the file being opened, once it is known, until its tab opens; null otherwise. */
    var openingName: String? by mutableStateOf(null)
        private set

    fun request(request: FileRequest) {
        if (opening && request.opens) return
        requests.trySend(request)
    }

    /**
     * Opens each of the files at [places] that dittoCAD opens, as dropped on the window: a tab each, in the order given,
     * one already open shown again. Files of any other kind are passed over; what was dropped is never refused whole.
     */
    fun openDropped(places: List<String>) {
        places.filter { it.substringAfterLast('.', "").lowercase() in FileForm.OPENED }
            .forEach { requests.trySend(FileRequest.OpenAt(it)) }
    }

    /** Does what is requested, in order, for as long as the window that calls it shows. */
    suspend fun serve() {
        for (request in requests) perform(request)
    }

    suspend fun perform(request: FileRequest) {
        try {
            performing(request)
        } finally {
            opening = false
            openingName = null
        }
    }

    private suspend fun performing(request: FileRequest) {
        val asked = TimeSource.Monotonic.markNow()
        // Opening shows it is under way from the moment it is asked for.
        if (request.opens) opening = true
        try {
            when (request) {
                FileRequest.Open -> files.pick()?.let { show(it, TimeSource.Monotonic.markNow()) }
                is FileRequest.OpenRecent -> openRecent(request.place, asked)
                is FileRequest.OpenAt -> openAt(request.place, asked)
                is FileRequest.OpenFrom -> show(files.fetch(request.url), asked)
                is FileRequest.Save -> if (save(request.session, request.ask, request.form, request.withDocument) &&
                    request.thenClose
                ) {
                    workspace.close(Tab.Part(request.session))
                }
                is FileRequest.ImportSketch -> importSketch(request.session, request.sketch)
                is FileRequest.ImportDocument -> importDocument(request.session, request.at)
                is FileRequest.RefreshImports -> refreshImports(request.session, request.file, request.asked)
                is FileRequest.FindImport -> findImport(request.session, request.file, request.at)
                is FileRequest.ExportSketch -> exportSketch(request.session, request.sketch)
                is FileRequest.ExportDrawing -> exportDrawing(request)
                is FileRequest.ExportMesh -> exportMesh(request)
                is FileRequest.SendToSlicer -> sendToSlicer(request)
            }
        } catch (failed: FileFailure) {
            workspace.notices.notify(workspace.shown, Notice(failed.message.orEmpty(), failed = true))
        }
    }

    private suspend fun openRecent(place: String, asked: TimeSource.Monotonic.ValueTimeMark) {
        try {
            openAt(place, asked)
        } catch (failed: FileFailure) {
            remember(place, keep = false)
            throw failed
        }
    }

    /** The file at [place], shown in its tab where it is open already. */
    private suspend fun openAt(place: String, asked: TimeSource.Monotonic.ValueTimeMark) {
        val placed = files as? PlacedFiles ?: return
        workspace.documents.firstOrNull { it.place == place }?.let { open -> return workspace.show(Tab.Part(open)) }
        show(placed.read(place), asked)
    }

    private suspend fun save(session: Session, ask: Boolean, form: FileForm?, withDocument: Boolean = false): Boolean {
        val (place, writing, carried) = where(session, ask, form) ?: return false
        if (writing == FileForm.FOLDER) return saveFolder(session, place)
        // A .step a document was opened from carries it, and is saved back as it came, the document inside (report 299).
        val keeps = writing in DOCUMENTS || carried || (writing == FileForm.STEP && place != null && place == session.place)
        val saved = files.write(bytesOf(session, writing, withDocument || keeps), session.title, place, writing) ?: return false
        // A plain STEP file or a mesh holds the geometry alone: the part is no more saved than it was, and keeps its file.
        if (!keeps) return true
        session.markSaved(saved.name, saved.place)
        saved.place?.let(::remember)
        return true
    }

    /**
     * [session] written as a folder, its own file at [place], or where none in a folder the user chooses (report 515);
     * false where they cancel.
     */
    private suspend fun saveFolder(session: Session, place: String?): Boolean {
        val placed = files as? PlacedFiles ?: throw FileFailure("dittoCAD here cannot write folders: save the document as one file")
        val root = place ?: placed.chooseFolder("Save ${session.title} as a folder")?.let { placed.placeIn(it, ROOT_NAME, FileForm.FOLDER) }
            ?: return false
        placed.writeFolder(root, ProjectFolder.write(session.saving()))
        session.markSaved(folderNameOf(root), root)
        remember(root)
        return true
    }

    /**
     * Where [session] is saved, and in what form: where it came from, in that form, unless [ask]ed or saved in another
     * [form]; a place null for the platform to ask; and whether a STEP file there carries the document. A document is
     * saved as a .dittocad, a .stepx, or a .step plain or carrying the document, whichever the user chooses in the save
     * dialog, the extension typed saying which (reports 297; owner, 2026-11-26); null where they cancel.
     */
    private suspend fun where(session: Session, ask: Boolean, form: FileForm?): Triple<String?, FileForm, Boolean>? {
        val from = session.place?.let(FileForm::of) ?: FileForm.PART
        val writing = form ?: from
        val place = session.place.takeUnless { ask || files !is PlacedFiles || writing != from }
        val choosing = place == null && form == null && writing in SAVED_AS
        if (!choosing || files !is PlacedFiles) return Triple(place, writing, false)
        return files.choose(session.title, listOf(writing) + (SAVED_AS - writing))?.let { Triple(it.place, it.form, it.withDocument) }
    }

    /** [session]'s document as a file in [form], a STEP file carrying the document where [withDocument]. */
    private suspend fun bytesOf(session: Session, form: FileForm, withDocument: Boolean): ByteArray = when (form) {
        FileForm.PART -> DocumentFormat.encode(session.saving()).encodeToByteArray()
        FileForm.STEP, FileForm.STEPX ->
            stepOf(session.saving(), session.title, embed = form == FileForm.STEPX || withDocument).encodeToByteArray()
        // A mesh is exported, never saved: it holds the volumes alone, as the mesh export settings make them.
        FileForm.STL, FileForm.THREE_MF, FileForm.OBJ -> error("a mesh is exported, not saved")
        // A part is never saved as a drawing: a DXF file opens as a part with no place, and holds one sketch.
        FileForm.DXF -> error("a sketch, not a part, is saved as DXF")
        // F3D archives are read, never written: a part opened from one is saved where the user says.
        FileForm.F3D -> error("a part is never saved as a Fusion archive")
        FileForm.PDF, FileForm.SVG -> error("a drawing, not a part, is written as ${form.extension}")
        FileForm.FOLDER -> error("a folder is written file by file")
    }

    /**
     * [document] as a STEP file, evaluated afresh away from the window, so the file is the document as it now stands; what
     * the file leaves out is said, never left to be found later.
     */
    private suspend fun stepOf(document: Document, title: String, embed: Boolean): String = try {
        writeStep(document, title, Clock.System.now().toString(), embed).also { written ->
            if (written.losses.isNotEmpty()) {
                workspace.notices.notify(workspace.shown, Notice("$title: " + written.losses.joinToString("; "), failed = false))
            }
        }.text
    } catch (unwritable: StepException) {
        throw FileFailure("$title could not be written as STEP: ${unwritable.message}", unwritable)
    }

    /** [document]'s volumes, of [parts] or of every part, meshed in [form] as [settings] say, evaluated afresh away from the window. */
    private suspend fun meshOf(
        document: Document,
        title: String,
        form: MeshForm,
        settings: MeshSettings,
        parts: Set<PartId>?,
    ): List<MeshFile> = try {
        writeMesh(document, title, Clock.System.now().toString(), MeshWanted(form, settings, parts))
    } catch (unwritable: StepException) {
        throw FileFailure("$title could not be meshed: ${unwritable.message}", unwritable)
    }

    private suspend fun exportMesh(request: FileRequest.ExportMesh) {
        val session = request.session
        val form = FileForm.entries.single { it.extension == request.form.extension }
        val settings = workspace.meshExporting.settings
        val meshes = meshOf(session.document, titleOf(session, request.parts), request.form, settings, request.parts)
        val single = meshes.singleOrNull()
        when {
            single != null -> files.write(single.bytes, fileNameOf(single.name), place = null, form)
            files is PlacedFiles -> {
                val folder = files.chooseFolder("Export ${meshes.size} ${form.kind} to") ?: return
                meshes.forEach { files.write(it.bytes, fileNameOf(it.name), files.placeIn(folder, fileNameOf(it.name), form), form) }
            }
            else -> meshes.forEach { files.write(it.bytes, fileNameOf(it.name), place = null, form) }
        }
    }

    private suspend fun sendToSlicer(request: FileRequest.SendToSlicer) {
        val title = titleOf(request.session, request.parts)
        val settings = workspace.meshExporting.settings.copy(files = MeshFiles.ONE)
        val mesh = meshOf(request.session.document, fileNameOf(title), request.slicer.form, settings, request.parts).single()
        workspace.slicers.send(mesh, request.slicer)
        workspace.notices.notify(workspace.shown, Notice("$title sent to ${request.slicer.name}", failed = false))
    }

    /** What a mesh of [parts] of [session]'s document is called: the one part's name, or else the document's title. */
    private fun titleOf(session: Session, parts: Set<PartId>?): String =
        parts?.singleOrNull()?.let { id -> session.document.partsById[id]?.name } ?: session.title

    private suspend fun importSketch(session: Session, sketch: FeatureId) {
        val current = sketchOf(session, sketch) ?: return
        val picked = files.pickText("Import DXF", FileForm.DXF.kind, listOf(FileForm.DXF.extension)) ?: return
        val read = readDxf(picked.text, picked.name, current)
        session.editSketch(sketch) { read.sketch }
        read.notice?.let { workspace.notices.notify(workspace.shown, Notice("${picked.name}: $it", failed = false)) }
    }

    private suspend fun importDocument(session: Session, at: String?) {
        val picked = pickedOr(at) ?: return
        val place = linkable(picked, session)
        session.importDocument(place, picked.name, sourceOf(picked))
    }

    /** The file at [at], read again by its place, or else the one the user picks; null when they cancel. */
    private suspend fun pickedOr(at: String?): OpenedFile? = when {
        at == null -> files.pick()
        files is PlacedFiles -> files.read(at)
        else -> throw FileFailure("$at cannot be read here by its place: pick it")
    }

    /**
     * The place [picked], a file [session] may import kept linked to it, is linked by: its place, or in the browser, which
     * keeps no place, its name; fails saying why where it may not be imported.
     */
    private fun linkable(picked: OpenedFile, session: Session): String {
        val place = picked.place ?: "${picked.name}.${picked.form.extension}"
        val why = when {
            picked.form !in IMPORTED -> "is neither a dittoCAD document nor a STEP file, which alone are imported kept linked"
            picked.place != null && picked.place == session.place -> "is this document: a document cannot import itself"
            else -> null
        }
        why?.let { throw FileFailure("${picked.name} $it") }
        return place
    }

    /** What [file], a dittoCAD document or a STEP file, holds, as a document: the document itself, or the STEP file's parts. */
    private suspend fun sourceOf(file: OpenedFile): Document = when (file.form) {
        FileForm.PART -> try {
            DocumentFormat.decode(file.text)
        } catch (unreadable: IllegalArgumentException) {
            throw FileFailure("${file.name} is not a document dittoCAD can read: ${unreadable.message}", unreadable)
        }
        FileForm.FOLDER -> folderOf(file)
        else -> readStep(file).document
    }

    /** The document in the folder [file] heads, read whole from its files. */
    private suspend fun folderOf(file: OpenedFile): Document {
        val placed = files as? PlacedFiles
        val place = file.place
        if (placed == null || place == null) throw FileFailure("dittoCAD here cannot read folders: open the document saved as one file")
        return try {
            ProjectFolder.read(placed.readFolder(place))
        } catch (unreadable: IllegalArgumentException) {
            throw FileFailure("${file.name} is not a folder dittoCAD can read: ${unreadable.message}", unreadable)
        }
    }

    /**
     * [session]'s imported parts made again as their files now make them, from [only] where given: a file that cannot be
     * read is said on each part from it, which stays as it was.
     */
    private suspend fun refreshImports(session: Session, only: String?, asked: Boolean) {
        val refreshed = session.importedFiles().filter { only == null || it == only }
        val placed = files as? PlacedFiles ?: return refreshed.forEach { file ->
            if (asked) findImport(session, file, at = null) else unreadable += file to "$file $PICK_AGAIN"
        }
        val gone = refreshed.flatMap { file ->
            try {
                session.refreshImportsFrom(file, sourceOf(placed.read(file))).also { unreadable -= file }
            } catch (failed: FileFailure) {
                unreadable += file to failed.message.orEmpty()
                emptyList()
            }
        }
        noticeGone(gone)
    }

    /** The file [session]'s parts imported from [file] came from, picked where it is now, linked there and read again. */
    private suspend fun findImport(session: Session, file: String, at: String?) {
        val picked = pickedOr(at) ?: return
        val place = linkable(picked, session)
        noticeGone(session.relinkImports(file, place, sourceOf(picked)))
        unreadable -= file
    }

    private fun noticeGone(gone: List<String>) {
        if (gone.isEmpty()) return
        workspace.notices.notify(
            workspace.shown,
            Notice("No longer in their files, left as they were: ${gone.joinToString()}", failed = false),
        )
    }

    /**
     * Refreshes each open document's imported parts as soon as their files are written, for as long as the window that
     * calls it shows.
     */
    suspend fun watchImports() {
        val placed = files as? PlacedFiles ?: return
        snapshotFlow { workspace.documents.flatMap { it.importedFiles() }.toSet() }.distinctUntilChanged().collectLatest { places ->
            placed.changes(places).collect { place ->
                workspace.documents.filter { place in it.importedFiles() }.forEach { request(FileRequest.RefreshImports(it, place)) }
            }
        }
    }

    private suspend fun exportSketch(session: Session, sketch: FeatureId) {
        val definition = sketchOf(session, sketch) ?: return
        val name = session.part.feature(sketch).name
        val text = SketchDxf.write(definition, session.evaluation.sketches[sketch]?.geometry, name)
        files.write(text.encodeToByteArray(), name, place = null, FileForm.DXF)
    }

    private suspend fun exportDrawing(request: FileRequest.ExportDrawing) {
        val made = request.session.drawn(request.drawing) ?: return
        val text = when (request.form) {
            FileForm.PDF -> SheetPdf.write(made.picture)
            FileForm.SVG -> SheetSvg.write(made.picture)
            else -> SheetDxf.write(made.picture)
        }
        files.write(text.encodeToByteArray(), made.drawn.drawing.name, place = null, request.form)
    }

    private fun readDxf(text: String, name: String, into: SketchDefinition): ReadSketch = try {
        SketchDxf.read(text, into)
    } catch (unreadable: IllegalArgumentException) {
        throw FileFailure("$name could not be read as DXF: ${unreadable.message}", unreadable)
    }

    /** [file] opened in a tab of its own, as asked for at [asked]: the workspace is told how long it took ([Workspace.opened]). */
    private suspend fun show(file: OpenedFile, asked: TimeSource.Monotonic.ValueTimeMark) {
        openingName = file.name
        var notice: String? = null
        // The solids a STEP file's reading read, for the tab's evaluations to take rather than read again.
        var solids: Evaluator? = null
        val (document, place) = when (file.form) {
            FileForm.PART -> try {
                DocumentFormat.decode(file.text) to file.place
            } catch (unreadable: IllegalArgumentException) {
                throw FileFailure("${file.name} is not a document dittoCAD can read: ${unreadable.message}", unreadable)
            }
            FileForm.FOLDER -> folderOf(file) to file.place
            FileForm.DXF -> {
                val read = readDxf(file.text, "${file.name}.${file.form.extension}", SketchDefinition())
                notice = read.notice?.let { "${file.name}: $it" }
                // A drawing is a sketch of a new part, saved where the user says.
                Document.of(Part(name = file.name).adding(file.name, SketchFeature(read.sketch)).first) to null
            }
            FileForm.STL, FileForm.THREE_MF, FileForm.OBJ -> throw FileFailure("${file.name} is a mesh, which dittoCAD writes for printing")
            FileForm.F3D -> {
                val opened = readF3d(file)
                notice = opened.notice
                // An F3D archive is imported, never written back: its volumes are saved where the user says.
                opened.document to null
            }
            // A PDF document is written from a drawing, and never offered to open.
            FileForm.PDF, FileForm.SVG -> error("a ${file.form.extension} file is never opened")
            FileForm.STEP, FileForm.STEPX -> {
                var opened = readStep(file)
                // A .step that carries a document, as one renamed from .stepx to publish it, opens as either (report 299).
                if (file.form == FileForm.STEP && opened.embedded) {
                    val asDocument = workspace.stepOpenings.ask(file.name) ?: return
                    if (!asDocument) opened = readStep(file, asDocument = false)
                }
                notice = opened.notice
                solids = opened.solids
                // Only a document read whole from its file is saved back there; geometry alone is saved where the user says.
                opened.document to file.place?.takeIf { opened.embedded }
            }
        }
        // The new tab shows how its making and meshing go from here.
        opening = false
        openingName = null
        val opening = OpenStart(file.name, asked, asked.elapsedNow(), workspace.opened)
        val title = file.place?.takeIf { file.form == FileForm.FOLDER }?.let(::folderNameOf) ?: file.name
        val session = Session(document, title, place, workspace.evaluations, opening, solids)
        // A document of several parts opens as a whole; one of a single part opens in that part.
        if (session.document.parts.size > 1) session.view.enterPart(null)
        workspace.open(session)
        readOn(session)
        // How the file was read is the new tab's to tell, and nothing went wrong.
        notice?.let { workspace.notices.notify(Tab.Part(session), Notice(it, failed = false)) }
        file.place?.let(::remember)
    }

    /** What [session], just opened, reads on from here: its imported parts as their files make them now, or each said to be unreadable. */
    private fun readOn(session: Session) {
        if (session.importedFiles().isNotEmpty()) request(FileRequest.RefreshImports(session))
    }

    private suspend fun readF3d(file: OpenedFile): OpenedStep = try {
        readF3d(checkNotNull(file.bytes), "${file.name}.${file.form.extension}")
    } catch (unreadable: ArchiveException) {
        throw FileFailure("${file.name} could not be read as a Fusion archive: ${unreadable.message}", unreadable)
    } catch (unreadable: StepException) {
        throw FileFailure("${file.name} could not be read as a Fusion archive: ${unreadable.message}", unreadable)
    }

    private suspend fun readStep(file: OpenedFile, asDocument: Boolean = true): OpenedStep = try {
        readStep(file.text, "${file.name}.${file.form.extension}", asDocument)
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
