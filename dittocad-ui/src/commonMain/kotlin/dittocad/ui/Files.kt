package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import com.isycat.editormodule.host.HostDialogs
import dittocad.exchange.archive.ArchiveException
import dittocad.exchange.fileText
import dittocad.exchange.picture.Picture
import dittocad.exchange.sheet.SheetDxf
import dittocad.exchange.sheet.SheetPdf
import dittocad.exchange.sheet.SheetSvg
import dittocad.exchange.step.StepException
import dittocad.model.document.AssemblyId
import dittocad.model.document.BoardLink
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.DrawingId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProjectFiles
import dittocad.model.document.ProjectPieces
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.hasImportsFrom
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.MeshFile
import dittocad.model.exchange.MeshFiles
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.MeshSettings
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.ReadSketch
import dittocad.model.exchange.SketchDxf
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * Where a save goes, [place], in the [form] its extension says; a .step or .stp the document is carried in where the
 * user chose STEP with the dittoCAD document for it ([withDocument]), as a .stepx always carries it. Where a [project] was
 * chosen instead of one file, it goes there; [onGitHub], it goes into a repository the user names next.
 */
class SaveChoice(val place: String, val withDocument: Boolean = false, val project: ProjectChoice? = null, val onGitHub: Boolean = false) {
    val form: FileForm get() = FileForm.of(place)
}

/** Where a save goes, null for wherever the platform asks, in the form it is [writing]; or the [project] it goes to instead. */
private data class SaveTo(val place: String?, val writing: FileForm, val carried: Boolean, val project: ProjectChoice? = null)

/** The extension a part's file has. */
const val PART_EXTENSION = "dittocad"

/**
 * The forms a part's file takes: dittoCAD's own document; a plain STEP file, geometry and names, which any CAD system
 * opens; a STEP file with the document embedded, which dittoCAD opens as the document and any other system as STEP;
 * for printing, the volumes meshed as STL, 3MF or OBJ, which dittoCAD writes and does not open; or a sketch as a DXF drawing,
 * which opens as a part of that one sketch. Each has its [media] type.
 */
enum class FileForm(
    val extension: String,
    private val kindSaid: () -> String,
    val media: String,
    val opens: Boolean = true,
    val binary: Boolean = false,
) {
    PART(PART_EXTENSION, { Language.spoken.dittocadParts() }, "application/yaml"),
    STEP("step", { Language.spoken.stepFiles() }, "model/step"),
    STEPX("stepx", { Language.spoken.stepFilesWithTheDittocadDocument() }, "model/step"),
    STL("stl", { Language.spoken.stlMeshes() }, "model/stl", opens = false),
    THREE_MF("3mf", { Language.spoken.t3mfPackages2() }, "model/3mf", opens = false),
    OBJ("obj", { Language.spoken.objMeshes() }, "model/obj", opens = false),
    DXF("dxf", { Language.spoken.dxfDrawings() }, "image/vnd.dxf"),
    F3D("f3d", { Language.spoken.fusion360Archives() }, "application/octet-stream", binary = true),
    PDF("pdf", { Language.spoken.pdfDocuments() }, "application/pdf", opens = false),
    SVG("svg", { Language.spoken.svgPictures() }, "image/svg+xml", opens = false),
    TRACE("dittotrace", { "dittoTRACE" }, "application/zip", opens = false, binary = true),
    ;

    /** The words, in the language spoken now. */
    val kind: String get() = kindSaid()

    companion object {
        private const val STP = "stp"

        /** The extensions a file to open may have: every form's that dittoCAD opens, STEP's shorter spelling beside STEP's. */
        val OPENED: List<String> =
            entries.filter { it.opens }.flatMap { listOfNotNull(it.extension, STP.takeIf { _ -> it == STEP }) }

        /** The extensions a whole document is saved with, its own first: .dittocad, .stepx, and STEP's two spellings. */
        val SAVED_AS_EXTENSIONS: List<String> = listOf(PART, STEPX, STEP).map { it.extension } + STP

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
class OpenedFile(
    val name: String,
    val text: String,
    val place: String?,
    val form: FileForm = FileForm.PART,
    val bytes: ByteArray? = null,
    val fileName: String = "$name.${form.extension}",
) {
    companion object {
        /** The file [bytes] are, named [name] with its extension: a binary form's kept as bytes, any other's as its text. */
        fun of(name: String, bytes: ByteArray, place: String?): OpenedFile {
            val form = FileForm.of(name)
            val base = name.substringBeforeLast('.')
            return if (form.binary) {
                OpenedFile(base, "", place, form, bytes, name)
            } else {
                OpenedFile(base, fileText(bytes), place, form, fileName = name)
            }
        }
    }
}

/** Where a part was saved: the file's name without the extension, and its place where the platform can find it again. */
class SavedFile(val name: String, val place: String?)

/** A file the user picked to read as text: its [name] with its extension, and what it holds. */
class PickedText(val name: String, val text: String)

/** A file the user picked, or let go of over the window: its [name] with its extension, and its [bytes]. */
class PickedFile(val name: String, val bytes: ByteArray)

/** Why a file could not be read or written, in words for the user. */
class FileFailure(message: String, cause: Throwable? = null, val missing: Boolean = false) : Exception(message, cause)

/** The platform's own ways to open and save files: the desktop's dialogs, or the browser's picker and downloads. */
interface DocumentFiles {
    val boards: BoardReader? get() = null

    suspend fun pickImport(): OpenedFile? = pick()

    suspend fun pickBoardProject(): OpenedFile? = pickImport()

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
    suspend fun pickText(title: String, kind: String, extensions: List<String>): PickedText? =
        pickFile(title, kind, extensions)?.let { PickedText(it.name, fileText(it.bytes)) }

    /** Asks as [pickText] does, for a file to read as its bytes: an image to import. */
    suspend fun pickFile(title: String, kind: String, extensions: List<String>): PickedFile? = null

    /** The file at the web address [url], to open as a part's file; fails with why where it cannot be fetched. */
    suspend fun fetch(url: String): OpenedFile = throw FileFailure("dittoCAD here cannot open files from web addresses")

    /** Whether the platform's file picker, drawn in the window, is open now. */
    val picking: Boolean get() = false

    /** What the host asks which file to open and where to save with; null where the platform has its own. */
    val dialogs: HostDialogs? get() = null

    /** The file dialog over the window while it asks; nothing where the platform asks in its own way, as a browser does. */
    @Composable
    fun Picker() = Unit
}

/** What the start page shows of a file it knows by its place. */
interface RecentPlaces {
    /** Whether the file at [place] is still there. */
    suspend fun isThere(place: String): Boolean = true

    /** The picture kept of the document at [place] as it is now; null where none is. */
    suspend fun picture(place: String): ImageBitmap? = null
}

/** Files found again by their place, projects among them: this computer's, or a repository's on GitHub ([GitHub]). */
interface ProjectStore : RecentPlaces {
    suspend fun read(place: String): OpenedFile

    /**
     * The files of the project whose own file is at [place], each by its place under it as [ProjectFiles.read] takes
     * them: the project's own files ([ProjectFiles.own]), never what lies beside them.
     */
    suspend fun readProject(place: String): Map<String, String> = throw FileFailure(CANNOT_READ_PROJECTS)

    /**
     * Writes [files], each by its place under the project's own file at [place], each made whole beside itself before it
     * replaces it, and takes away those of [gone], a piece's ([ProjectPieces.stale]), no other file touched; where [gone]
     * is null, the whole project was written, and every one of the project's own files it no longer holds goes
     * ([ProjectFiles.stale]). Where [git] is given, initializes git in the project directory once the files are written.
     */
    suspend fun writeProject(place: String, files: Map<String, String>, gone: Set<String>? = null, git: ProjectGitSetup? = null): Unit =
        throw FileFailure("dittoCAD here cannot write projects: save it as a dittoCAD file")

    /**
     * The piece of the project whose own file is at [place] that the file at [piece] heads, opened by itself
     * ([ProjectPieces.open]): only its files and those it names are read.
     */
    suspend fun openPiece(place: String, piece: String): ProjectPieces.Opened = throw FileFailure(CANNOT_READ_PROJECTS)

    /**
     * The place of the own file of the project the file at [place], a piece of one, belongs to: found in the nearest
     * directory above it that has one ([ProjectFiles.rootOf]), asked where several there say so; null where none does,
     * or the user cancels.
     */
    suspend fun projectOf(place: String): String? = null
}

/** Files the platform can find again by their place, as the desktop's are: recent files, and saving where a part came from. */
interface PlacedFiles :
    DocumentFiles,
    ProjectStore {
    /**
     * The place of each of the files at [places] each time it is written, a burst of writes said once, for as long as it
     * is collected; nothing where the platform cannot watch files.
     */
    fun changes(places: Set<String>): Flow<String> = emptyFlow()

    /**
     * Asks where to save [name], as one of [forms], the first suggested, the user choosing among them as a save dialog's
     * "Save as type" does, and a project [onGitHub] where that is offered; the place chosen, its form read from its extension, or null when
     * the user cancels.
     */
    suspend fun choose(name: String, forms: List<FileForm>, onGitHub: Boolean): SaveChoice?

    /** Asks, under [title], for a folder to write several files in; its place, or null when the user cancels. */
    suspend fun chooseFolder(title: String): String?

    /**
     * Asks, under [title], where a project goes (decision 16): a directory called [name] suggested, its own file
     * [ProjectFiles.ROOT] in it, or its own file under any name ending in `.dittocad`; that file's place and optional git
     * setup, the project's files written beside it, or null when the user cancels.
     */
    suspend fun chooseProject(title: String, name: String): ProjectChoice? = null

    /** The place of a file named [name], in [form], in the folder at [folder]. */
    fun placeIn(folder: String, name: String, form: FileForm): String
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
    data class OpenAt(val place: String, val board: BoardLink? = null) : FileRequest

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
        /** Saved as a project (decision 16), a `.dittocad` file for each top-level row, where the user chooses. */
        val asProject: Boolean = false,
        /** Saved as the project whose own file is at this place, chosen already, as one in a repository on GitHub is. */
        val project: String? = null,
    ) : FileRequest

    /** A DXF drawing the user picks, its curves added to [session]'s sketch [sketch]. */
    data class ImportSketch(val session: Session, val sketch: FeatureId) : FileRequest

    /**
     * A dittoCAD document or STEP file, the one at [at] or else one the user picks, its parts imported into [session] kept
     * linked to it (report 516).
     */
    data class ImportDocument(val session: Session, val at: String? = null, val board: BoardLink? = null) : FileRequest

    data class SwitchBoard(val session: Session, val assembly: AssemblyId, val board: BoardLink) : FileRequest

    /** An image put in [session]'s document, or in a new one where null: the one the user picks, or those [let] go of at [at]. */
    data class ImportImage(val session: Session?, val let: List<suspend () -> PickedFile>? = null, val at: Offset? = null) : FileRequest

    /**
     * [session]'s parts imported from other files made again as those files now make them, from [file] alone where it is
     * given (report 516). Where the platform cannot read a file again by itself, as the browser cannot, each is picked
     * again by the user where [asked], as Reimport all asks, and otherwise said to need it.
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

/** What is being meshed, [title], and where it goes, [where]: as the opening bar says it ([PartFiles.meshing]). */
class Meshing(val title: String, val where: String)

/** What a file a document imports from needs where the platform cannot read it again by itself, as the browser cannot. */
val PICK_AGAIN: String get() = Language.spoken.isReadHereOnlyWhenIt()

/** The forms of the files a document imports parts from kept linked: dittoCAD documents and STEP files. */
private val IMPORTED = setOf(FileForm.PART, FileForm.STEP, FileForm.STEPX)

/** Why a project cannot be opened where the platform cannot find files by their place, as a browser cannot. */
private val CANNOT_READ_PROJECTS: String get() = Language.spoken.dittocadHereCannotReadProjectsOpen()

/** The last step of [place], a file's name. */
private fun fileNameIn(place: String): String = place.split('/', '\\').last { it.isNotEmpty() }

/**
 * What a project whose own file is at [place] is called: the directory it heads where its file is [ProjectFiles.ROOT],
 * else its file's name.
 */
internal fun projectTitleOf(place: String): String {
    val steps = place.split('/', '\\').filter { it.isNotEmpty() }
    val file = steps.lastOrNull() ?: return place
    return if (file == ProjectFiles.ROOT) steps.dropLast(1).lastOrNull() ?: file else file.substringBeforeLast('.')
}

/** The forms a document is saved in, the whole of it kept: dittoCAD's own, and STEP with the document inside. */
private val DOCUMENTS = listOf(FileForm.PART, FileForm.STEPX)

// What Save as offers: the document's own forms, and STEP, geometry and names alone or carrying the document.
private val SAVED_AS = DOCUMENTS + FileForm.STEP

/** Where files are read from and written to: GitHub's repositories, or this computer where it finds files by their place. */
internal class Stores(private val here: PlacedFiles?, private val gitHub: ProjectStore?) {
    fun of(place: String): ProjectStore? = if (isOnGitHub(place)) gitHub else here
}

/** Where the user saves [session], a document in [writing]'s form, and as what; null where they cancel or go on to GitHub. */
private suspend fun PlacedFiles.chosen(workspace: Workspace, session: Session, writing: FileForm): SaveTo? {
    val chosen = choose(session.title, listOf(writing) + (SAVED_AS - writing), workspace.gitHubOffered) ?: return null
    if (chosen.onGitHub) workspace.connectGitHub(session)
    return SaveTo(chosen.place, chosen.project?.let { writing } ?: chosen.form, chosen.withDocument, chosen.project)
        .takeIf { !chosen.onGitHub }
}

/**
 * Opening and saving the [workspace]'s parts through the platform's [files], one request at a time, and the files
 * opened or saved lately, kept in [preferences] where the platform can find them again.
 */
class PartFiles(
    private val workspace: Workspace,
    private val files: DocumentFiles,
    private val preferences: Preferences,
    /** The projects in repositories on GitHub, where dittoCAD is connected to it. */
    gitHub: ProjectStore? = null,
) {
    /** What each file is read from and written to. */
    internal val stores = Stores(files as? PlacedFiles, gitHub)

    private val inPage = SavedInPage(workspace)

    private val requests = Channel<FileRequest>(Channel.UNLIMITED)

    /** Whether documents can be saved as projects here: where the platform finds files again by their place. */
    val writesProjects: Boolean get() = files is PlacedFiles

    /** The places of the own files of the projects open or saved: each saved back as its project, file by file. */
    internal val projects = mutableSetOf<String>()

    /** The pieces of projects open by themselves, by the place of the file each was opened from, which it is saved back as. */
    internal val pieces = mutableMapOf<String, OpenPiece>()

    /** Bumped whenever project or piece membership changes, so Compose readers of [projectRootOf] recompose reactively. */
    var projectMembershipRevision: Int by mutableIntStateOf(0)
        internal set

    /** The workspace and platform file store backing open project reload. */
    internal val owner: Workspace get() = workspace

    private fun storeOf(place: String): ProjectStore? = stores.of(place)

    /** A piece of the project whose own file is at [root], called [title], as it was last read or saved. */
    internal class OpenPiece(val root: String, val piece: ProjectPieces.Piece, val title: String)

    /** The places of the files opened or saved lately, the latest first. */
    var recent: List<String> by mutableStateOf(
        preferences[RECENT]?.lines()?.filter { it.isNotBlank() && storeOf(it) != null }.orEmpty(),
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
     * Why each file that open documents import parts from could not be read when last reimported, by its place: said on
     * each part from it until it is read again.
     */
    var unreadable: Map<String, String> by mutableStateOf(emptyMap())
        private set

    /**
     * What is being meshed and where it goes, as Print and Export mesh mesh the volumes, from the moment it is asked for
     * until it is written: the window says so at once, never sitting still for the seconds a large model takes.
     */
    var meshing: Meshing? by mutableStateOf(null)
        private set

    /** The name of the file being opened, once it is known, until its tab opens; null otherwise. */
    var openingName: String? by mutableStateOf(null)
        private set

    fun request(request: FileRequest) {
        if (opening && request.opens) return
        // Print or Export mesh asked again while meshing is the same ask: it is not queued to run a second time.
        if (meshing != null && (request is FileRequest.ExportMesh || request is FileRequest.SendToSlicer)) return
        requests.trySend(request)
    }

    /**
     * Opens each of the files at [places] that dittoCAD opens, as dropped on the window: a tab each, in the order given,
     * one already open shown again. Files of any other kind are passed over; what was dropped is never refused whole.
     */
    fun openDropped(places: List<String>) {
        places.filter(files::opensDropped)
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
                is FileRequest.OpenAt -> openAt(request.place, asked, request.board)
                is FileRequest.OpenFrom -> show(files.fetch(request.url), asked)
                is FileRequest.Save -> if (saved(request) && request.thenClose && !request.session.dirty) {
                    workspace.close(Tab.Part(request.session))
                }
                is FileRequest.ImportSketch -> importSketch(request.session, request.sketch)
                is FileRequest.ImportDocument -> importDocument(request.session, request.at, request.board)
                is FileRequest.SwitchBoard -> request.applyTo(files)
                is FileRequest.ImportImage -> importImage(request)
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
            // A repository out of reach now is no reason to forget it.
            remember(place, keep = isOnGitHub(place))
            throw failed
        }
    }

    /** The file at [place], shown in its tab where it is open already. */
    private suspend fun openAt(place: String, asked: TimeSource.Monotonic.ValueTimeMark, board: BoardLink? = null) {
        if (board != null && FileForm.of(place) == FileForm.TRACE) return workspace.openBoard(FilePath.of(place), board.board)
        if (FileForm.of(place) == FileForm.TRACE) workspace.host?.let { return it.open(FilePath.of(place)) }
        val placed = storeOf(place) ?: return
        workspace.documents.firstOrNull { it.place == place }?.let { open -> return workspace.show(Tab.Part(open)) }
        // Its tab opens as it is asked for, before a byte is read.
        val reading = workspace.openReading(nameOfPlace(place))
        try {
            show(placed.read(place), asked, reading)
        } finally {
            workspace.close(reading)
        }
    }

    /** The files that are a project's own or a piece of one, each saved back as part of its project. */
    internal val inProjects: Set<String> get() = projects + pieces.keys

    /**
     * Saves [session] where it came from, as Save does, a project or a piece of one too, and returns once it is written:
     * false where the user cancelled a choice of where; a write that fails throws [FileFailure] saying why.
     */
    internal suspend fun saveNow(session: Session): Boolean = saved(FileRequest.Save(session, ask = false))

    /** Does [request]: a project saved as one where asked, or where it is one and is saved where it came from. */
    private suspend fun saved(request: FileRequest.Save): Boolean {
        val place = request.session.place
        return when {
            request.project != null -> saveProject(request.session, ProjectChoice(request.project))
            request.asProject -> projectChosen(request.session)?.let { saveProject(request.session, it) } == true
            !request.ask && request.form == null && place != null && place in projects ->
                saveProject(request.session, ProjectChoice(place))
            !request.ask && request.form == null && place != null && place in pieces -> savePiece(request.session, place)
            else -> save(request.session, request.ask, request.form, request.withDocument)
        }
    }

    private suspend fun save(session: Session, ask: Boolean, form: FileForm?, withDocument: Boolean = false): Boolean {
        val to = where(session, ask, form) ?: return false
        return to.project?.let { saveProject(session, it) } ?: saveFile(session, to, withDocument)
    }

    private suspend fun saveFile(session: Session, to: SaveTo, withDocument: Boolean): Boolean {
        val (place, writing, carried) = to
        // A .step a document was opened from carries it, and is saved back as it came, the document inside (report 299).
        val keeps = writing in DOCUMENTS || carried || (writing == FileForm.STEP && place != null && place == session.place)
        val saved = files.write(bytesOf(session, writing, withDocument || keeps, place), session.title, place, writing) ?: return false
        // A plain STEP file or a mesh holds the geometry alone: the part is no more saved than it was, and keeps its file.
        if (!keeps) return true
        session.markSaved(saved.name, saved.place)
        saved.place?.let(::remember)
        return true
    }

    private fun writingTo(place: String): ProjectStore =
        storeOf(place) ?: throw FileFailure("dittoCAD here cannot write projects: save it as a dittoCAD file")

    /** Where the user chooses to save [session] as a project; null where they cancel. */
    private suspend fun projectChosen(session: Session): ProjectChoice? =
        (files as? PlacedFiles)?.chooseProject(Language.spoken.saveAsAProject(session.title), session.title)

    /** [session] written as the project [chosen] (report 515, decision 16). */
    private suspend fun saveProject(session: Session, chosen: ProjectChoice): Boolean {
        val root = chosen.place
        return writeProject(session, projectTitleOf(root), root) { saving ->
            writingTo(root).writeProject(root, ProjectFiles.write(saving, fileNameIn(root)), git = chosen.git)
            projects += root
        }
    }

    /** [session], a piece of a project opened from [place], written back: only its files and the project's own. */
    private suspend fun savePiece(session: Session, place: String): Boolean {
        val open = pieces.getValue(place)
        return writeProject(session, open.title, place, open.root) { saving ->
            val saved = ProjectPieces.write(saving, open.piece, fileNameIn(open.root))
            writingTo(open.root).writeProject(open.root, saved.files, ProjectPieces.stale(open.piece, saved.files.keys))
            pieces[place] = OpenPiece(open.root, saved.piece, open.title)
        }
    }

    private suspend fun writeProject(
        session: Session,
        title: String,
        place: String,
        root: String = place,
        write: suspend (Document) -> Unit,
    ): Boolean {
        val taken = session.document
        val groups = session.view.groups
        val held = groups.held
        write(session.saving().savingBoardPaths(root))
        projectMembershipRevision++
        val changed = groups.changed && groups.held !== held
        session.markSaved(title, place, taken)
        if (changed) groups.changed = true
        workspace.host?.saved(session)
        remember(place)
        workspace.git.onProjectSaved(root)
        return true
    }

    /**
     * Where [session] is saved, and in what form: where it came from, in that form, unless [ask]ed or saved in another
     * [form]; a place null for the platform to ask; and whether a STEP file there carries the document. A document is
     * saved as a .dittocad, a .stepx, or a .step plain or carrying the document, whichever the user chooses in the save
     * dialog, the extension typed saying which (reports 297); null where they cancel.
     */
    private suspend fun where(session: Session, ask: Boolean, form: FileForm?): SaveTo? {
        val from = session.place?.let(FileForm::of) ?: FileForm.PART
        val writing = form ?: from
        val place = session.place.takeUnless { ask || files !is PlacedFiles || writing != from }
        val choosing = place == null && form == null && writing in SAVED_AS
        val placed = files as? PlacedFiles
        return when {
            !choosing -> SaveTo(place, writing, false)
            placed == null -> SaveTo(place, writing, false).takeIf { inPage.asFile(session, ask) }
            else -> placed.chosen(workspace, session, writing)
        }
    }

    /** [session]'s document as a file in [form], a STEP file carrying the document where [withDocument]. */
    private suspend fun bytesOf(session: Session, form: FileForm, withDocument: Boolean, place: String?): ByteArray = when (form) {
        FileForm.PART -> partBytes(session.saving().savingBoardPaths(place))
        FileForm.STEP, FileForm.STEPX ->
            stepOf(session.saving().savingBoardPaths(place), session.title, form == FileForm.STEPX || withDocument).encodeToByteArray()
        // A mesh is exported, never saved: it holds the volumes alone, as the mesh export settings make them.
        FileForm.STL, FileForm.THREE_MF, FileForm.OBJ -> error("a mesh is exported, not saved")
        // A part is never saved as a drawing: a DXF file opens as a part with no place, and holds one sketch.
        FileForm.DXF -> error("a sketch, not a part, is saved as DXF")
        FileForm.TRACE -> throw FileFailure("A part cannot be saved as a dittoTRACE project")
        // F3D archives are read, never written: a part opened from one is saved where the user says.
        FileForm.F3D -> error("a part is never saved as a Fusion archive")
        FileForm.PDF, FileForm.SVG -> error("a drawing, not a part, is written as ${form.extension}")
    }

    /**
     * [document] as a STEP file, evaluated afresh away from the window, so the file is the document as it now stands; what
     * the file leaves out is said, never left to be found later.
     */
    private suspend fun stepOf(document: Document, title: String, embed: Boolean): String =
        stepWritten(document, title, embed).also { (_, losses) ->
            if (losses.isNotEmpty()) {
                workspace.notices.notify(
                    workspace.shown,
                    Notice("$title: " + losses.joinToString("; "), failed = false),
                )
            }
        }.first

    /** [document]'s volumes, of [parts] or of every part, meshed in [form] as [settings] say, evaluated afresh away from the window. */
    private suspend fun meshOf(
        session: Session,
        title: String,
        form: MeshForm,
        settings: MeshSettings,
        parts: Set<PartId>?,
    ): List<MeshFile> = try {
        // The window's evaluations and the volumes meshed ahead are read, never made again.
        val wanted = MeshWanted(form, settings, parts, session.evaluationsAtRest(), session.printMeshes)
        writeMesh(session.document, title, Clock.System.now().toString(), wanted).also {
            wanted.meshes?.let(session::keepPrintMeshes)
        }
    } catch (unwritable: StepException) {
        throw FileFailure("$title could not be meshed: ${unwritable.message}", unwritable)
    }

    private suspend fun exportMesh(request: FileRequest.ExportMesh) {
        val session = request.session
        val form = FileForm.entries.single { it.extension == request.form.extension }
        val settings = workspace.meshExporting.settings
        val title = titleOf(session, request.parts)
        val meshes = meshingFor(title, "as ${request.form.extension.uppercase()}") {
            meshOf(session, title, request.form, settings, request.parts)
        }
        val single = meshes.singleOrNull()
        when {
            single != null -> files.write(single.bytes, fileNameOf(single.name), place = null, form)
            files is PlacedFiles -> {
                val folder = files.chooseFolder(Language.spoken.exportTo(meshes.size, form.kind)) ?: return
                meshes.forEach { files.write(it.bytes, fileNameOf(it.name), files.placeIn(folder, fileNameOf(it.name), form), form) }
            }
            else -> meshes.forEach { files.write(it.bytes, fileNameOf(it.name), place = null, form) }
        }
    }

    private suspend fun sendToSlicer(request: FileRequest.SendToSlicer) {
        val title = titleOf(request.session, request.parts)
        val settings = workspace.meshExporting.settings.copy(files = MeshFiles.ONE)
        meshingFor(title, "for ${request.slicer.name}") {
            meshOf(request.session, fileNameOf(title), request.slicer.form, settings, request.parts).single()
                .also { workspace.slicers.send(it, request.slicer) }
        }
        workspace.notices.notify(workspace.shown, Notice(Language.spoken.sentTo(title, request.slicer.name), failed = false))
    }

    /** Does [work], meshing [title] [where], said as it goes ([meshing]). */
    private suspend fun <T> meshingFor(title: String, where: String, work: suspend () -> T): T {
        meshing = Meshing(title, where)
        return try {
            work()
        } finally {
            meshing = null
        }
    }

    /** What a mesh of [parts] of [session]'s document is called: the one part's name, or else the document's title. */
    private fun titleOf(session: Session, parts: Set<PartId>?): String =
        parts?.singleOrNull()?.let { id -> session.document.partsById[id]?.name } ?: session.title

    private suspend fun importSketch(session: Session, sketch: FeatureId) {
        val current = sketchOf(session, sketch) ?: return
        val picked = files.pickText(Language.spoken.importDxf(), FileForm.DXF.kind, listOf(FileForm.DXF.extension)) ?: return
        val read = readDxf(picked.text, picked.name, current)
        session.editSketch(sketch) { read.sketch }
        read.notice?.let { workspace.notices.notify(workspace.shown, Notice("${picked.name}: $it", failed = false)) }
    }

    private suspend fun importImage(request: FileRequest.ImportImage) {
        val picked = request.let?.map { it() }
            ?: listOfNotNull(files.pickFile(Language.spoken.importImage(), Language.spoken.images(), Picture.EXTENSIONS))
        if (picked.isEmpty()) return
        val pictures = picked.map { file ->
            val picture = withContext(offWindowFiles) { Picture.of(file.bytes) }
            file.name.substringBeforeLast('.') to (picture ?: throw FileFailure(Language.spoken.couldNotBeReadAsAnImage(file.name)))
        }
        val session = request.session ?: workspace.newSession().also { workspace.open(Tab.Part(it)) }
        // A tool open ends first, as another tool started ends it: an image is no part of its work, to go with it. A move
        // over a feature open in its context ends alone, then the feature's own.
        session.leaveTool()
        if (session.openTool() != null) session.leaveTool()
        // Where each goes is found before any is put there, which picks it.
        val places = pictures.mapIndexed { index, (_, picture) -> session.imagePlace(picture, request.at)?.beside(index) }
        session.oneStep.of {
            pictures.zip(places).forEach { (named, place) -> place?.let { session.addImage(named.first, named.second, it) } }
        }
    }

    private suspend fun importDocument(session: Session, at: String?, board: BoardLink?) {
        val picked = pickedOr(at) ?: return
        val place = linkable(picked, session)
        if (picked.form == FileForm.TRACE) {
            val chosen = workspace.chooseBoard(files, picked, board) ?: return
            return session.importBoard(linkable(chosen.file, session), chosen.snapshot.sources.single(), chosen.snapshot.choices)
        }
        session.importDocument(place, picked.name, sourceOf(picked))
    }

    /** The file at [at], read again by its place, or else the one the user picks; null when they cancel. */
    private suspend fun pickedOr(at: String?): OpenedFile? = when {
        at == null -> files.pickImport()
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
            picked.form !in IMPORTED && !(picked.form == FileForm.TRACE && files.boards != null) ->
                Language.spoken.isNeitherADittocadDocumentNor()
            picked.place != null && picked.place == session.place -> Language.spoken.isThisDocumentADocumentCannot()
            else -> null
        }
        why?.let { throw FileFailure("${picked.name} $it") }
        return place
    }

    /** What [file], a dittoCAD document or a STEP file, holds, as a document: the document itself, or the STEP file's parts. */
    private suspend fun sourceOf(file: OpenedFile): Document = when (file.form) {
        FileForm.PART -> documentOf(file).first
        else -> readStep(file).document
    }

    /**
     * The document a `.dittocad` [file] holds, and the place it is saved back to: a document's file read whole; a
     * project's own file, its project read from the files under it; a piece of a project, an assembly's or a part's or
     * an element's file, that piece by itself, read from its files and those it names alone.
     */
    private suspend fun documentOf(file: OpenedFile, reader: CoroutineContext = offWindow): Pair<Document, String?> {
        val window = coroutineContext.minusKey(Job)
        return withContext(reader) {
            val tree = readable(file) { DocumentFormat.parse(file.text) }
            when {
                ProjectFiles.isRoot(tree) -> withContext(window) { placeOf(file).let { root -> projectAt(root) to root } }
                !DocumentFormat.isDocument(tree) -> withContext(window) { pieceOf(file, rootOfPiece(file)) to file.place }
                else -> readable(file) { DocumentFormat.decodeTree(tree) }.resolvingBoardPaths(file.place) to file.place
            }
        }
    }

    /** What [read] makes of [file], or why it cannot be read as a document. */
    private inline fun <T> readable(file: OpenedFile, read: () -> T): T = try {
        read()
    } catch (unreadable: IllegalArgumentException) {
        throw FileFailure("${file.name} is not a document dittoCAD can read: ${unreadable.message}", unreadable)
    }

    /** Where [file] is on this machine, which a project is read from. */
    private fun placeOf(file: OpenedFile): String = file.place ?: throw FileFailure(CANNOT_READ_PROJECTS)

    /** The own file of the project [file] is a piece of, found in a directory above it. */
    private suspend fun rootOfPiece(file: OpenedFile): String {
        val place = placeOf(file)
        val placed = storeOf(place) ?: throw FileFailure(CANNOT_READ_PROJECTS)
        return placed.projectOf(place)
            ?: throw FileFailure("${file.name} is a piece of a project, and no directory above it has the project's own file")
    }

    /** The piece of the project whose own file is at [root] that [file] heads, read by itself. */
    private suspend fun pieceOf(file: OpenedFile, root: String): Document {
        val place = placeOf(file)
        val placed = checkNotNull(storeOf(place))
        val opened = try {
            placed.openPiece(root, place)
        } catch (unreadable: IllegalArgumentException) {
            throw FileFailure("${file.name} is not a piece of a project dittoCAD can read: ${unreadable.message}", unreadable)
        }
        val title = opened.document.assemblies.firstOrNull { it.id.value == opened.head }?.name
            ?: opened.document.parts.first { it.id.value == opened.head }.name
        pieces[place] = OpenPiece(root, opened.piece, title)
        projectMembershipRevision++
        return opened.document.openingBoardPaths(root)
    }

    /** The document of the project whose own file is at [root], read whole from its files. */
    private suspend fun projectAt(root: String): Document {
        val placed = storeOf(root) ?: throw FileFailure(CANNOT_READ_PROJECTS)
        return try {
            ProjectFiles.read(placed.readProject(root), fileNameIn(root)).openingBoardPaths(root).also {
                projects += root
                projectMembershipRevision++
            }
        } catch (unreadable: IllegalArgumentException) {
            throw FileFailure("${projectTitleOf(root)} is not a project dittoCAD can read: ${unreadable.message}", unreadable)
        }
    }

    /**
     * [session]'s imported parts made again as their files now make them, from [only] where given: a file that cannot be
     * read is said on each part from it, which stays as it was.
     */
    private suspend fun refreshImports(session: Session, only: String?, asked: Boolean) {
        val refreshed = if (only == null) session.importedFiles() else listOfNotNull(only.takeIf { session.document.hasImportsFrom(it) })
        val placed = files as? PlacedFiles ?: return refreshed.forEach { file ->
            if (asked) findImport(session, file, at = null) else unreadable += file to "$file $PICK_AGAIN"
        }
        val gone = refreshed.flatMap { file ->
            try {
                refreshSource(session, file, file, placed.read(file)).also { unreadable -= file }
            } catch (failed: FileFailure) {
                val detail = failed.message.takeUnless { failed.missing && FileForm.of(file) == FileForm.TRACE }
                unreadable += file to detail.orEmpty()
                emptyList()
            }
        }
        noticeGone(gone)
    }

    /** The file [session]'s parts imported from [file] came from, picked where it is now, linked there and read again. */
    private suspend fun findImport(session: Session, file: String, at: String?) {
        val picked = pickedOr(at) ?: return
        val place = linkable(picked, session)
        noticeGone(refreshSource(session, file, place, picked))
        unreadable -= file
    }

    private suspend fun refreshSource(session: Session, file: String, place: String, picked: OpenedFile): List<String> {
        if (picked.form == FileForm.TRACE || FileForm.of(file) == FileForm.TRACE) {
            session.refreshBoards(files, file, place, picked)
            return emptyList()
        }
        val source = sourceOf(picked)
        return if (file == place) session.refreshImportsFrom(file, source) else session.relinkImports(file, place, source)
    }

    private fun noticeGone(gone: List<String>) {
        if (gone.isEmpty()) return
        workspace.notices.notify(
            workspace.shown,
            Notice(Language.spoken.noLongerInTheirFilesLeft(gone.joinToString()), failed = false),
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

    /**
     * [file] opened in a tab of its own, as asked for at [asked]: the workspace is told how long it took
     * ([Workspace.opened]). The tab is there while the file is read, [reading] where it was opened already, its document
     * taking its place once read; it goes where the file cannot be opened.
     */
    private suspend fun show(file: OpenedFile, asked: TimeSource.Monotonic.ValueTimeMark, reading: Tab.Reading? = null) {
        val tab = reading ?: workspace.openReading(file.name)
        try {
            read(file, asked, tab)
        } finally {
            workspace.close(tab)
        }
    }

    private suspend fun read(file: OpenedFile, asked: TimeSource.Monotonic.ValueTimeMark, reading: Tab.Reading) {
        openingName = file.name
        val opened = documentRead(file) ?: return
        val (document, place, notice, solids) = opened
        // The new tab shows how its making and meshing go from here.
        opening = false
        openingName = null
        val session = sessionOf(document, place, file.name, OpenStart(file.name, asked, asked.elapsedNow(), workspace.opened), solids)
        workspace.replace(reading, Tab.Part(session))
        readOn(session)
        if (opened.imported) session.askAboutNearFillets(solids)
        // How the file was read is the new tab's to tell, and nothing went wrong.
        notice?.let { workspace.notices.notify(Tab.Part(session), Notice(it, failed = false)) }
        (place ?: file.place)?.let(::remember)
    }

    /**
     * What [file] holds, read as Open reads it in whatever form it is: its document, the place it is saved back to (none
     * where only its geometry is read, or it is imported), what the reading has to tell, and the solids a STEP file's
     * reading read. A .step carrying a document asks whether it opens as that document unless [asking] is false, which
     * opens it so; null where the user cancels.
     */
    private suspend fun documentRead(file: OpenedFile, asking: Boolean = true, reader: CoroutineContext = offWindow): DocumentRead? {
        var notice: String? = null
        // The solids a STEP file's reading read, for the tab's evaluations to take rather than read again.
        var solids: Evaluator? = null
        var imported = false
        val (document, place) = when (file.form) {
            FileForm.PART -> documentOf(file, reader)
            FileForm.TRACE -> throw FileFailure("Open ${file.name} in dittoTRACE")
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
                imported = true
                // An F3D archive is imported, never written back: its volumes are saved where the user says.
                opened.document to null
            }
            // A PDF document is written from a drawing, and never offered to open.
            FileForm.PDF, FileForm.SVG -> error("a ${file.form.extension} file is never opened")
            FileForm.STEP, FileForm.STEPX -> {
                var opened = readStep(file)
                // A .step that carries a document, as one renamed from .stepx to publish it, opens as either (report 299).
                if (file.form == FileForm.STEP && opened.embedded && asking) {
                    val asDocument = workspace.stepOpenings.ask(file.name) ?: return null
                    if (!asDocument) opened = readStep(file, asDocument = false)
                }
                notice = opened.notice
                solids = opened.solids
                imported = !opened.embedded
                // Only a document read whole from its file is saved back there; geometry alone is saved where the user says.
                opened.document.openingBoardPaths(file.place) to file.place?.takeIf { opened.embedded }
            }
        }
        return DocumentRead(document, place, notice, solids, imported)
    }

    /** The document a crash copy [file] keeps, in the form it was kept in ([documentBytes]). */
    internal suspend fun keptDocument(file: OpenedFile): Document = checkNotNull(documentRead(file, asking = false)).document

    /** A file's document as read ([documentRead]); [imported] where it was made from another system's geometry, not read as it was saved. */
    private data class DocumentRead(
        val document: Document,
        val place: String?,
        val notice: String?,
        val solids: Evaluator?,
        val imported: Boolean,
    )

    /**
     * The document [file] holds, in any form dittoCAD opens, a project's or a piece of one too, as a session not yet shown,
     * read as Open reads it: what the editor module host opens as a document ([DocumentType]); null where the user cancels.
     * A crash copy ([kept]) is dittoCAD's own and is read as the document it carries, never asked about.
     */
    internal suspend fun sessionOf(file: OpenedFile, kept: Boolean = false, reader: CoroutineContext = offWindow): Session? {
        val asked = TimeSource.Monotonic.markNow()
        val opened = documentRead(file, asking = !kept, reader = reader) ?: return null
        val (document, place, notice, solids) = opened
        return sessionOf(document, place, file.name, OpenStart(file.name, asked, asked.elapsedNow(), workspace.opened), solids)
            .also { session ->
                notice?.let { workspace.notices.notify(Tab.Part(session), Notice(it, failed = false)) }
                if (!kept) (place ?: file.place)?.let(::remember)
                if (!kept && opened.imported) session.askAboutNearFillets(solids)
            }
    }

    private fun sessionOf(document: Document, place: String?, name: String, opening: OpenStart, solids: Evaluator?): Session =
        Session(document, place?.let(::titleAt) ?: name, place, workspace.evaluations, opening, solids).also { session ->
            // A document of several parts opens as a whole; one of a single part opens in that part.
            if (session.document.parts.size > 1) session.view.enterPart(null)
        }

    /** What a document saved at [place] is called, where it is a piece of a project or a project's own file. */
    private fun titleAt(place: String): String? = pieces[place]?.title ?: place.takeIf { it in projects }?.let(::projectTitleOf)

    /** What [session], just opened, reads on from here: its imported parts as their files make them now, or each said to be unreadable. */
    internal fun readOn(session: Session) {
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

    /** What a file at [place] is called on its tab while it is read: its name, without its folder or extension. */
    private fun nameOfPlace(place: String): String = place.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')

    /**
     * Notes [place] among the files used lately, as opening or saving it does; [keep] false takes it off, and no longer
     * takes it for a project's or a piece's unless it is open.
     */
    internal fun remember(place: String, keep: Boolean = true) {
        recent = ((if (keep) listOf(place) else emptyList()) + recent.filterNot { it == place }).take(RECENT_FILES)
        preferences[RECENT] = recent.joinToString("\n").ifEmpty { null }
        if (keep || workspace.documents.any { it.place == place }) return
        projects -= place
        pieces -= place
    }

    private companion object {
        const val RECENT = "files.recent"
        const val RECENT_FILES = 10
    }
}

/**
 * The own file of the project [place] belongs to when [place] is an open project or a piece of one; null for
 * standalone files or unsaved documents. Reads [PartFiles.projectMembershipRevision] for reactive Compose tracking.
 */
fun PartFiles.projectRootOf(place: String?): String? {
    projectMembershipRevision
    if (place == null) return null
    return if (place in projects) place else pieces[place]?.root
}

/**
 * Whether the file at [place] is a project's own or a piece of one as it now stands, known as such from here on: a
 * document reopened by other means than Open is saved back with its project, never over it as one file.
 */
suspend fun PartFiles.rejoinsProject(place: String): Boolean = try {
    stores.of(place)?.read(place)?.let { file -> keptDocument(file) }
    place in inProjects
} catch (_: FileFailure) {
    false
}

/**
 * Reloads open project and piece sessions whose root lives inside [repoRoot] from disk after a Git operation changed
 * the working tree. Returns null on success or the first read problem encountered.
 */
suspend fun PartFiles.reloadOpenProjects(repoRoot: String): String? {
    val placed = stores.of(repoRoot) ?: return null
    val prefix = repoRoot.replace('\\', '/').trimEnd('/').lowercase() + "/"
    var firstProblem: String? = null
    owner.documents.forEach { session ->
        val place = session.place ?: return@forEach
        val root = projectRootOf(place) ?: return@forEach
        val inRepo = owner.git.activeFor(session)?.repoRoot?.let { samePath(it, repoRoot) } == true ||
            root.replace('\\', '/').lowercase().startsWith(prefix)
        if (!inRepo) return@forEach
        val problem = reloadOneProjectSession(placed, session, place, root)
        if (problem != null && firstProblem == null) firstProblem = problem
    }
    return firstProblem
}

private suspend fun PartFiles.reloadOneProjectSession(placed: ProjectStore, session: Session, place: String, root: String): String? = try {
    when {
        place in projects -> {
            val reloaded = ProjectFiles.read(placed.readProject(place), fileNameIn(place))
            session.reloadFromDisk(reloaded.openingBoardPaths(place), projectTitleOf(place), place)
            null
        }
        place in pieces -> {
            val opened = placed.openPiece(root, place)
            val title = opened.document.assemblies.firstOrNull { it.id.value == opened.head }?.name
                ?: opened.document.parts.first { it.id.value == opened.head }.name
            pieces[place] = PartFiles.OpenPiece(root, opened.piece, title)
            projectMembershipRevision++
            session.reloadFromDisk(opened.document.openingBoardPaths(root), title, place)
            null
        }
        else -> null
    }
} catch (failed: FileFailure) {
    failed.message ?: place
} catch (unreadable: IllegalArgumentException) {
    unreadable.message ?: place
}

/** [document], called [title], as STEP text, carrying the document where [embed]; with what STEP leaves out of the geometry. */
private suspend fun stepWritten(document: Document, title: String, embed: Boolean): Pair<String, List<String>> = try {
    writeStep(document, title, Clock.System.now().toString(), embed).let { it.text to it.losses }
} catch (unwritable: StepException) {
    throw FileFailure("$title could not be written as STEP: ${unwritable.message}", unwritable)
}

/**
 * [document], called [title], as a file in [form] that holds it whole, as the editor module host's Save, Save as and crash
 * copies write it: a .dittocad, or STEP carrying the document; with what STEP leaves out of the geometry.
 */
internal suspend fun documentBytes(document: Document, title: String, form: FileForm): Pair<ByteArray, List<String>> = when (form) {
    FileForm.PART -> partBytes(document) to emptyList()
    FileForm.STEP, FileForm.STEPX -> stepWritten(document, title, embed = true).let { (text, losses) -> text.encodeToByteArray() to losses }
    else -> throw FileFailure("a document is saved as ${SAVED_AS.joinToString { ".${it.extension}" }}, never .${form.extension}")
}

/** [document] as a .dittocad's bytes, written off the window's thread: the images in it may be large. */
private suspend fun partBytes(document: Document): ByteArray =
    withContext(offWindow) { DocumentFormat.encode(document).encodeToByteArray() }
