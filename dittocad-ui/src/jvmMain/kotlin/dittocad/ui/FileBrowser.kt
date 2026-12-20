package dittocad.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.withContext
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/** One row of a folder in the file picker: a folder or a file, its size in bytes and when it last changed, in ms. */
class FileEntry(val path: Path, val name: String, val folder: Boolean, val size: Long, val modified: Long, val hidden: Boolean = false)

/** What the file picker sorts a folder's rows by. Folders always come before files. */
enum class FileSort { NAME, MODIFIED, SIZE }

/** What the file picker asks for: a file to open, where to save one, or a folder. Its main button says [confirm]. */
enum class PickerMode(private val confirmSaid: () -> String) {
    OPEN({ Language.spoken.pickerOpen() }),
    SAVE({ Language.spoken.pickerSave() }),
    FOLDER({ Language.spoken.pickerChooseDirectory() }),
    ;

    /** The main button's words, in the language spoken now. */
    val confirm: String get() = confirmSaid()
}

/** A kind of file the picker offers, by its [name] and the [extensions] (no dot) its files end in. */
data class FileType(val name: String, val extensions: List<String>) {
    fun matches(fileName: String): Boolean = extensions.any { fileName.endsWith(".$it", ignoreCase = true) }

    /** As the picker lists it: `STEP files (*.step, *.stp)`. */
    val label: String get() = "$name (${extensions.joinToString(", ") { "*.$it" }})"
}

/**
 * What a picker is asked: under [title], in [mode], files of [types] (the first chosen at first; none for any file),
 * [name] suggested where it saves, starting at [start] (a folder, or a file whose folder it opens at).
 */
class PickerRequest(
    val title: String,
    val mode: PickerMode,
    val types: List<FileType> = emptyList(),
    val name: String = "",
    val start: Path? = null,
    val confirm: String = mode.confirm,
    val offerGit: Boolean = false,
)

/** What is at a location: a folder, a file, or nothing. */
enum class PathKind { FOLDER, FILE, NONE }

/**
 * The folders a picker has been in, for Back and Forward, and the one open now ([folder]; null for the computer's
 * drives). Each move is told to [moved], which leaves the folder before it behind.
 */
class FolderHistory(start: Path?, private val moved: () -> Unit) {
    var folder: Path? by mutableStateOf(start?.toAbsolutePath()?.normalize())
        private set

    private val back = mutableStateListOf<Path?>()
    private val forward = mutableStateListOf<Path?>()
    val canGoBack: Boolean get() = back.isNotEmpty()
    val canGoForward: Boolean get() = forward.isNotEmpty()
    val canGoUp: Boolean get() = folder != null

    /** Opens [to] (null for the drives), remembering where it was for Back. */
    fun go(to: Path?) {
        val target = to?.toAbsolutePath()?.normalize()
        if (target == folder) return
        back.add(folder)
        forward.clear()
        show(target)
    }

    fun goBack() {
        val to = back.removeLastOrNull() ?: return
        forward.add(folder)
        show(to)
    }

    fun goForward() {
        val to = forward.removeLastOrNull() ?: return
        back.add(folder)
        show(to)
    }

    private fun show(to: Path?) {
        folder = to
        moved()
    }
}

/**
 * What a file picker shows, apart from how it draws: the folder open ([folder], gone through by [history]), its rows
 * read off the interface's thread ([load]), those that [query], the [type] and [showHidden] let through in [sort] order
 * ([shown]), and the row selected ([cursor]); what each mode chooses ([choice]) and the rows renamed or made ([edits]).
 * One row is selected at a time. Adapted from moonshine-engine's picker.
 */
class FileBrowser(val request: PickerRequest, start: Path?, internal val io: CoroutineContext, internal val os: HostOs = HOST_OS) {
    val mode: PickerMode get() = request.mode

    val history = FolderHistory(start) {
        entries = emptyList()
        cursorPath = null
        query = ""
        problem = null
        selectOnLoad = null
        // Going to another folder leaves a rename as a click elsewhere does: what was typed is taken.
        edits.leave()
    }

    /** Runs work that outlives a click, as a rename taken as the user leaves it; set by the picker that shows this. */
    var launcher: (suspend () -> Unit) -> Unit = {}

    /** The folder open; null for the computer, its drives. */
    val folder: Path? get() = history.folder

    /** The open folder's rows as last read, in no order. */
    var entries: List<FileEntry> by mutableStateOf(emptyList())
        private set

    /** Whether the open folder is being read. */
    var loading by mutableStateOf(false)
        private set

    /** Why the open folder, or what was typed, dropped or named, cannot be taken; null where nothing is wrong. */
    var problem: String? by mutableStateOf(null)

    /** The name filter typed into the search box: rows whose names hold it, any case. */
    var query by mutableStateOf("")
        private set

    /** The kind of file shown and saved as; null for every file. */
    var type: FileType? by mutableStateOf(request.types.firstOrNull())
        private set

    /** Whether hidden files and folders show. */
    var showHidden by mutableStateOf(false)

    var sort by mutableStateOf(FileSort.NAME)
        private set
    var descending by mutableStateOf(false)
        private set

    /** The name to save as, extension and all, as typed. */
    var name by mutableStateOf(suggestedName())

    val choice = FileChoice(this)
    val edits = RowEdits(this)

    /** The rows shown, in order. */
    val shown: List<FileEntry> by derivedStateOf {
        val order = when (sort) {
            FileSort.NAME -> NaturalOrder.compareBy(FileEntry::name)
            FileSort.MODIFIED -> compareBy<FileEntry> { it.modified }.then(NaturalOrder.compareBy(FileEntry::name))
            FileSort.SIZE -> compareBy<FileEntry> { it.size }.then(NaturalOrder.compareBy(FileEntry::name))
        }
        val files = if (descending) order.reversed() else order
        // Folders have no size: sorted by size, they keep their names' order.
        val folders = if (sort == FileSort.SIZE) NaturalOrder.compareBy(FileEntry::name) else files
        entries.filter(::visible).sortedWith { x, y ->
            when {
                x.folder != y.folder -> if (x.folder) -1 else 1
                x.folder -> folders.compare(x, y)
                else -> files.compare(x, y)
            }
        }
    }

    /** The row selected, by path: sorting, filtering or reading the folder again moves rows, never which row it is. */
    private var cursorPath by mutableStateOf<Path?>(null)

    /** The index in [shown] of the row selected; -1 for none. */
    val cursor: Int by derivedStateOf { cursorPath?.let { at -> shown.indexOfFirst { it.path == at } } ?: -1 }

    /** The row selected, where one is shown. */
    val selected: FileEntry? get() = shown.getOrNull(cursor)

    /** The row selected once the folder it is in is read: the folder just left by going up, or a file typed or dropped. */
    private var selectOnLoad: Path? = null

    private fun visible(entry: FileEntry): Boolean {
        val listed = if (mode == PickerMode.FOLDER) entry.folder else entry.folder || allows(entry.name)
        val found = query.isBlank() || entry.name.contains(query.trim(), ignoreCase = true)
        return listed && found && (showHidden || !entry.hidden)
    }

    /** The name a save starts with: the one asked for, with the type's extension. */
    private fun suggestedName(): String = type?.let { withExtension(request.name, it) } ?: request.name

    /** Whether a file named [fileName] shows: of the [type] chosen, or any where every file shows. */
    fun allows(fileName: String): Boolean = type?.matches(fileName) ?: true

    /** Shows files of [chosen], or every file for null; a name being saved takes [chosen]'s extension in place of the last. */
    fun choose(chosen: FileType?) {
        val was = type?.extensions?.firstOrNull { name.endsWith(".$it", ignoreCase = true) }
        type = chosen
        if (mode == PickerMode.SAVE && chosen != null && was != null) name = withExtension(name.dropLast(was.length + 1), chosen)
    }

    /** Filters the rows by [text] as it is typed, the first row left showing selected, so Enter takes it. */
    fun search(text: String) {
        if (text == query) return
        query = text
        cursorPath = if (text.isNotBlank()) shown.firstOrNull()?.path else null
    }

    /** Opens the folder holding the open one, the row of the one left selected; from a drive's top, the drives. */
    fun goUp() {
        val from = folder ?: return
        history.go(from.parent)
        selectOnLoad = from
    }

    /**
     * Reads the open folder's rows on [io], never the interface's thread: a folder of thousands of files, or one on a
     * slow or sleeping drive, never holds a frame. A move to another folder while it reads leaves what it read unused.
     */
    suspend fun load() {
        val reading = folder
        loading = true
        val read = withContext(io) { runCatching { if (reading == null) drives() else list(reading) } }
        loading = false
        if (reading != folder) return
        read.onSuccess { rows ->
            entries = rows
            problem = null
            selectWanted(rows)
        }.onFailure { failure ->
            entries = emptyList()
            problem = Language.spoken.pickerCantBeRead(reading ?: Language.spoken.pickerTheDrives(), why(failure, os))
        }
    }

    /** Reads the open folder again, keeping the row selected where it is still there. */
    suspend fun refresh() {
        val at = folder
        val read = withContext(io) { runCatching { if (at == null) drives() else list(at) } }
        if (at != folder) return
        read.onSuccess { rows ->
            entries = rows
            if (rows.none { it.path == cursorPath }) cursorPath = null
            selectWanted(rows)
        }
    }

    private fun selectWanted(rows: List<FileEntry>) {
        selectOnLoad?.let { at -> if (rows.any { it.path == at }) cursorPath = at }
        selectOnLoad = null
    }

    fun sortBy(by: FileSort) {
        descending = if (sort == by) !descending else by != FileSort.NAME
        sort = by
    }

    /** A click on the row at [index]: selects it; saving, a file's name becomes the name to save as. */
    fun click(index: Int) {
        val row = shown.getOrNull(index) ?: return
        cursorPath = row.path
        if (mode == PickerMode.SAVE && !row.folder) name = row.name
    }

    /** Moves the selection [by] rows, kept within the rows; from none, to the first or the last. */
    fun move(by: Int) {
        val rows = shown
        if (rows.isEmpty()) return
        click(if (cursor < 0) (if (by > 0) 0 else rows.lastIndex) else (cursor + by).coerceIn(0, rows.lastIndex))
    }

    /** Opens the folder [path] is in, its row selected now where it is listed, or once it is read. */
    internal fun select(path: Path) {
        val parent = path.parent ?: return
        if (parent != folder) history.go(parent)
        selectOnLoad = path
        if (entries.any { it.path == path }) cursorPath = path
    }

    companion object {
        val NEW_FOLDER: String get() = Language.spoken.pickerNewDirectory()

        /** What no file's name may hold on one system or another, and why not; null where [name] can name a file. */
        fun nameProblem(name: String): String? = when {
            name.isBlank() -> Language.spoken.pickerNameNeeded()
            name.any { it in "\\/:*?\"<>|" || it < ' ' } -> Language.spoken.pickerNameCannotHold()
            name.trimEnd() != name || name.endsWith('.') -> Language.spoken.pickerNameCannotEnd()
            else -> null
        }

        /** [text] without the quotes a copied location often carries. */
        fun unquoted(text: String): String = text.trim().removeSurrounding("\"").removeSurrounding("'").trim()

        /** [name] with [type]'s first extension added, unless it already ends in one of the type's. */
        fun withExtension(name: String, type: FileType): String =
            if (name.isEmpty() || type.matches(name)) name else "$name.${type.extensions.first()}"

        /**
         * Where a picker asked to start at [start] opens: there if a folder, its folder if a file, else [last], or
         * home. It looks at the disk, so is called off the interface's thread.
         */
        fun startFolder(start: Path?, last: Path?): Path? = sequenceOf(start, start?.parent, last, Path.of(System.getProperty("user.home")))
            .filterNotNull().map { it.toAbsolutePath().normalize() }
            .firstOrNull { runCatching { it.isDirectory() }.getOrDefault(false) }

        /** The rows of [folder], unsorted. Rows whose attributes can't be read still show, as unknown size and date. */
        fun list(folder: Path): List<FileEntry> = Files.newDirectoryStream(folder).use { stream ->
            stream.map { path ->
                val attributes = runCatching { Files.readAttributes(path, BasicFileAttributes::class.java) }.getOrNull()
                    ?: runCatching { Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull()
                FileEntry(
                    path,
                    path.name,
                    attributes?.isDirectory ?: false,
                    if (attributes?.isDirectory == false) attributes.size() else -1L,
                    attributes?.lastModifiedTime()?.toMillis() ?: 0L,
                    path.name.startsWith(".") || runCatching { Files.isHidden(path) }.getOrDefault(false),
                )
            }
        }

        /** The computer's drives, as its roots, such as `C:\` and `D:\`, or `/`. */
        fun drives(): List<FileEntry> = java.nio.file.FileSystems.getDefault().rootDirectories.map { root ->
            FileEntry(root, root.toString().removeSuffix("\\").removeSuffix("/").ifEmpty { "/" }, true, -1L, 0L)
        }

        /** Why [failure] stopped a read or write, in words for the user; on macOS, where a refusal is put right. */
        fun why(failure: Throwable, os: HostOs): String = when (failure) {
            is AccessDeniedException -> if (os == HostOs.MAC) {
                Language.spoken.pickerAccessDeniedMac()
            } else {
                Language.spoken.pickerAccessDenied()
            }
            is NoSuchFileException -> Language.spoken.pickerNoLongerThere()
            is FileAlreadyExistsException -> Language.spoken.pickerIsAlreadyThere(failure.file?.let { Path.of(it).name }.orEmpty())
            is FileSystemException -> failure.reason ?: failure::class.simpleName.orEmpty()
            else -> failure.message ?: failure::class.simpleName.orEmpty()
        }
    }
}

/** What is at [path], looked at on [io], never the interface's thread: a path on a sleeping drive takes a while. */
internal suspend fun kindOf(path: Path, io: CoroutineContext): PathKind = withContext(io) {
    runCatching {
        when {
            path.isDirectory() -> PathKind.FOLDER
            path.isRegularFile() -> PathKind.FILE
            else -> PathKind.NONE
        }
    }.getOrDefault(PathKind.NONE)
}

/** [text] as a location, from [base] where it is not whole; `~` is home. Null where it is none. */
internal fun locationOf(base: Path?, text: String): Path? {
    if (text.isEmpty()) return null
    val home = System.getProperty("user.home")
    val expanded = if (text == "~" || text.startsWith("~/") || text.startsWith("~\\")) home + text.drop(1) else text
    return try {
        val path = Path.of(expanded)
        (if (path.isAbsolute || base == null) path else base.resolve(path)).toAbsolutePath().normalize()
    } catch (_: InvalidPathException) {
        null
    }
}

/** Names in the order people expect: any case, and numbers by value, so `part 2` comes before `part 10`. */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val x = pieces(a)
        val y = pieces(b)
        val first = x.zip(y).map { (p, q) -> piece(p, q) }.firstOrNull { it != 0 }
        return first ?: (x.size - y.size).takeIf { it != 0 } ?: a.compareTo(b)
    }

    private val PIECES = Regex("""\d+|\D""")

    /** [text] in pieces: each run of digits whole, every other character alone. */
    private fun pieces(text: String): List<String> = PIECES.findAll(text).map { it.value }.toList()

    private fun piece(p: String, q: String): Int = if (p[0].isDigit() && q[0].isDigit()) {
        val x = p.trimStart('0')
        val y = q.trimStart('0')
        if (x.length != y.length) x.length - y.length else x.compareTo(y)
    } else {
        p.lowercase().compareTo(q.lowercase())
    }

    /** Orders by the name [of] gives each. */
    fun <T> compareBy(of: (T) -> String): Comparator<T> = Comparator { a, b -> compare(of(a), of(b)) }
}
