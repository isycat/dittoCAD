package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name

/**
 * What a file picker's [browser] chooses, by its mode: opening, a file; saving, where its name goes, asked before it
 * replaces a file ([replacing]); choosing a folder, a folder. A location typed, pasted or dropped is taken the same way.
 */
class FileChoice(private val browser: FileBrowser) {
    /** The file a save would replace, asked about before it is; null where nothing is asked. */
    var replacing: Path? by mutableStateOf(null)
        private set

    private val mode get() = browser.mode

    /**
     * Opening the row at [index], as a double click or Enter does: a folder opens in the picker; a file is chosen to open,
     * or, saving, saved over once asked. Returns what is chosen, or null where a folder opened or something is asked.
     */
    suspend fun activate(index: Int): Path? {
        val row = browser.shown.getOrNull(index) ?: return null
        if (row.folder) return null.also { browser.history.go(row.path) }
        browser.click(index)
        return when (mode) {
            PickerMode.OPEN -> row.path
            PickerMode.SAVE -> saveTarget()
            PickerMode.FOLDER -> null
        }
    }

    /**
     * What the main button chooses: opening, the file selected (a folder selected opens); saving, where the name says;
     * choosing a folder, the folder selected, or the one open where none is. Null where nothing is chosen yet, and why
     * is said in the browser's problem where there is a reason.
     */
    suspend fun confirm(): Path? = when (mode) {
        PickerMode.OPEN -> browser.selected?.let { activate(browser.cursor) }
            ?: null.also { browser.problem = Language.spoken.pickerSelectFileToOpen() }
        PickerMode.SAVE -> saveTarget()
        PickerMode.FOLDER ->
            browser.selected?.path ?: browser.folder
                ?: null.also { browser.problem = Language.spoken.pickerOpenDirectoryToChoose() }
    }

    /** Replaces the file asked about: it is what is chosen. */
    fun replace(): Path? = replacing.also { replacing = null }

    /** Keeps the file asked about, choosing nothing yet. */
    fun keep() {
        replacing = null
    }

    /** Where saving goes: the name in the open folder, with the type's extension where it has none of the asked types'. */
    private suspend fun saveTarget(): Path? {
        val typed = FileBrowser.unquoted(browser.name)
        val at = browser.folder
        val path = at?.let { locationOf(it, typed) }
        val target = path?.let(::typedAs)
        val kind = target?.let { kindOf(it, browser.io) }
        browser.problem = when {
            typed.isEmpty() -> Language.spoken.pickerTypeNameToSave()
            at == null -> Language.spoken.pickerOpenDirectoryToSaveIn()
            path == null -> Language.spoken.pickerNotAName(typed)
            else -> null
        }
        return when {
            path == null || target == null -> null
            kindOf(path, browser.io) == PathKind.FOLDER -> null.also { openFolder(path) }
            target.parent?.let { kindOf(it, browser.io) } != PathKind.FOLDER -> null.also {
                browser.problem =
                    Language.spoken.pickerNoDirectoryToSaveIn(target.parent)
            }
            kind == PathKind.FOLDER -> null.also { browser.problem = Language.spoken.pickerIsADirectory(target.name) }
            kind == PathKind.FILE -> null.also { replacing = target }
            else -> target
        }
    }

    /** Opens [folder] named where the name was, the name put back to the one asked for. */
    private fun openFolder(folder: Path) {
        browser.history.go(folder)
        browser.name = browser.type?.let { FileBrowser.withExtension(browser.request.name, it) } ?: browser.request.name
    }

    /** [path] named as the type chosen: as it is where it ends in one of the asked types' extensions, else with the type's added. */
    private fun typedAs(path: Path): Path {
        val chosen = browser.type ?: return path
        return if (browser.request.types.any {
                it.matches(path.name)
            }
        ) {
            path
        } else {
            path.resolveSibling(FileBrowser.withExtension(path.name, chosen))
        }
    }

    /**
     * A location typed or pasted into the location field, or a file or folder dropped from the system's file manager: a
     * folder opens; a file is chosen to open where its type is asked for, or, saving, its folder opens with its name to
     * save as; choosing a folder, its folder opens. Anything else says why not. Returns what is chosen, if anything.
     */
    suspend fun typed(text: String): Path? {
        if (text.isBlank()) return null
        val path = pathOf(FileBrowser.unquoted(text))?.let { locationOf(browser.folder, it) }
            ?: return null.also { browser.problem = Language.spoken.pickerNotALocation(text.trim()) }
        return when (kindOf(path, browser.io)) {
            PathKind.FOLDER -> null.also { browser.history.go(path) }
            PathKind.FILE -> file(path)
            PathKind.NONE -> null.also { nothingAt(path) }
        }
    }

    /** Files dropped from the system's file manager: the first does what typing its location does. */
    suspend fun dropped(paths: List<String>): Path? = paths.firstOrNull()?.let { typed(pathOf(it) ?: it) }

    private fun file(path: Path): Path? {
        val opens = mode == PickerMode.OPEN && browser.allows(path.name)
        if (!opens) browser.select(path)
        when {
            mode == PickerMode.OPEN && !opens -> browser.problem = Language.spoken.pickerNotOneOf(path.name, browser.type?.label.orEmpty())
            mode == PickerMode.SAVE -> browser.name = path.name
        }
        return path.takeIf { opens }
    }

    private suspend fun nothingAt(path: Path) {
        val parent = path.parent
        if (mode == PickerMode.SAVE && parent != null && kindOf(parent, browser.io) == PathKind.FOLDER) {
            browser.history.go(parent)
            browser.name = path.name
        } else {
            browser.problem = Language.spoken.pickerNothingAt(path)
        }
    }
}

/** Renaming a row of a file picker's [browser] in place, and making a new folder in the one open. */
class RowEdits(private val browser: FileBrowser) {
    /** The row being renamed, its new name typed in place; null where none is. */
    var renaming: Path? by mutableStateOf(null)
        private set
    var renameText by mutableStateOf("")

    /** Starts renaming the row selected, its name typed over in place. */
    fun startRename() {
        val row = browser.selected ?: return
        renaming = row.path
        renameText = row.name
    }

    /** Stops renaming, the name as it was: Escape. */
    fun stopRename() {
        renaming = null
    }

    /** Renames the row being renamed to what is typed; what stands in the way is said, and it stays to type. */
    suspend fun commitRename() {
        val from = renaming ?: return
        if (renamed(from, renameText)) renaming = null
    }

    /**
     * Leaves the rename any way but Escape: a click elsewhere, another row, another folder. What is typed is taken, as
     * Enter takes it (docs/ux-standards.md §8, Leaving a field), the rename made off the interface's thread; where it is
     * refused, the foot says why and the row is renamed again where it is still shown.
     */
    fun leave() {
        val from = renaming ?: return
        val typed = renameText
        renaming = null
        browser.launcher {
            if (!renamed(from, typed) && browser.folder == from.parent) {
                renaming = from
                renameText = typed
            }
        }
    }

    /** [from] renamed to [typed]; whether it is, or needed nothing. */
    private suspend fun renamed(from: Path, typed: String): Boolean {
        val to = FileBrowser.unquoted(typed)
        if (to == from.name) return true
        browser.problem = FileBrowser.nameProblem(to)
        if (browser.problem != null) return false
        val target = from.resolveSibling(to)
        return withContext(browser.io) { runCatching { Files.move(from, target) } }.fold(
            onSuccess = {
                // The row stays selected under its new name, where its folder is still the one open.
                if (browser.folder == target.parent) browser.select(target)
                browser.refresh()
                true
            },
            onFailure = {
                browser.problem = Language.spoken.pickerCantRename(from.name, FileBrowser.why(it, browser.os))
                false
            },
        )
    }

    /** Makes a new directory in the open one, named New directory (or New directory 2 where that is taken), selected and being renamed. */
    suspend fun newFolder() {
        val at = browser.folder ?: return run { browser.problem = Language.spoken.pickerOpenDirectoryToMake() }
        val made = withContext(browser.io) {
            runCatching {
                val free = generateSequence(1) { it + 1 }.map { if (it == 1) FileBrowser.NEW_FOLDER else "${FileBrowser.NEW_FOLDER} $it" }
                    .first { !Files.exists(at.resolve(it)) }
                Files.createDirectory(at.resolve(free))
            }
        }
        made.onSuccess { created ->
            browser.select(created)
            browser.refresh()
            startRename()
        }.onFailure { browser.problem = Language.spoken.pickerCantMakeDirectory(at, FileBrowser.why(it, browser.os)) }
    }
}
