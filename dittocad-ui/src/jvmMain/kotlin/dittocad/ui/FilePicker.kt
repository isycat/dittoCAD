package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

/** The parts of the file picker the keyboard moves between (Tab, F6), in their order. */
enum class PickerArea { PLACES, LOCATION, SEARCH, LIST, GIT_REMOTE, NAME, BUTTONS }

/** The buttons at the picker's foot, in their order: the keyboard moves between them with Left and Right. */
enum class PickerButton { CANCEL, CONFIRM }

/**
 * dittoCAD's one file picker, drawn in its own window over everything else, never the system's dialog: every file and
 * folder it asks for (open, save, save as, export, import, a folder to write in) is asked here, the same layout, keys and
 * behaviour each time ([ask]). One question at a time; a second waits for the first to be answered. Its keys are read
 * from the keymap ([key]), its places from the system ([places]), and every folder is read off the interface's thread.
 */
class FilePicker(
    private val places: () -> List<PlaceGroup> = { placesOf(HOST_OS, RunningPlaces()) },
    private val os: HostOs = HOST_OS,
    private val io: CoroutineContext = offWindowFiles,
) {
    /** What is being asked now, shown while it waits for an answer, and where the keyboard is in it. */
    inner class Asking(
        val request: PickerRequest,
        val browser: FileBrowser,
        val places: List<PlaceGroup>,
        private val scope: CoroutineScope,
    ) {
        internal val answer = CompletableDeferred<Path?>()

        /** The picker asking this. */
        val picker: FilePicker get() = this@FilePicker

        init {
            browser.launcher = { work -> launch(work) }
        }

        /** The part of the picker the keyboard is in. */
        var area by mutableStateOf(if (request.mode == PickerMode.SAVE) PickerArea.NAME else PickerArea.SEARCH)

        /** Whether the location shows as text to type or paste over, rather than as folders to click. */
        var editingLocation by mutableStateOf(false)
            private set

        /** The location as typed, its caret and what of it is selected: all of it as it opens, so typing or pasting replaces it. */
        var location by mutableStateOf(TextFieldValue(""))

        /** The location's text; set, its caret at its end. */
        var locationText: String
            get() = location.text
            set(text) {
                location = TextFieldValue(text, TextRange(text.length))
            }

        /**
         * What of the name is selected: as the keyboard reaches it, the name without its extension, as Windows' save
         * dialog selects it, so what is typed replaces the name and keeps the type.
         */
        var nameSelection by mutableStateOf(baseOf(browser.name))

        /** The place the keyboard is on in the side, while it is there. */
        var placeCursor by mutableStateOf(0)

        /** The button the keyboard is on, while it is at the foot. */
        var button by mutableStateOf(PickerButton.CONFIRM)

        /** The places in the side's order, one after another. */
        val allPlaces: List<FilePlace> = places.flatMap { it.places }

        /** Whether Save as project initializes git in the project directory. */
        var setUpGit by mutableStateOf(false)

        /** Optional git remote URL (`.git` or normal `https` web link) configured when [setUpGit] is on. */
        var gitRemote by mutableStateOf("")

        /** The areas the keyboard moves between, in order: git remote when offered and enabled, name only where it saves. */
        val areas: List<PickerArea>
            get() = PickerArea.entries.filter { area ->
                when (area) {
                    PickerArea.NAME -> request.mode == PickerMode.SAVE
                    PickerArea.GIT_REMOTE -> request.offerGit && setUpGit
                    else -> true
                }
            }

        /** Checks the optional git remote URL before confirming; sets [FileBrowser.problem] and returns false if invalid. */
        fun validGitSetup(): Boolean {
            if (!request.offerGit || !setUpGit) return true
            if (ProjectGit.parseRemote(gitRemote) !is RemoteInput.Invalid) return true
            browser.problem = Language.spoken.pickerGitRemoteInvalid()
            moveTo(PickerArea.GIT_REMOTE)
            return false
        }

        /** The labels with underlined letters, their letters, and what each does: the main button, then the name field. */
        val mnemonics: List<Pair<String, Int?>> = listOfNotNull(request.confirm, NAME_LABEL.takeIf { request.mode == PickerMode.SAVE })
            .let { labels -> labels.zip(mnemonicsOf(labels)) }

        /** Moves the keyboard to [to], the location turned to text to type in there and back to folders elsewhere. */
        fun moveTo(to: PickerArea) {
            area = to
            editingLocation = to == PickerArea.LOCATION
            if (editingLocation) location = browser.folder?.toString().orEmpty().let { TextFieldValue(it, TextRange(0, it.length)) }
            if (to == PickerArea.NAME) nameSelection = baseOf(browser.name)
            if (to == PickerArea.PLACES) placeCursor = allPlaces.indexOfFirst { it.path == browser.folder }.coerceAtLeast(0)
        }

        fun launch(work: suspend () -> Unit) {
            scope.launch { work() }
        }

        /** Answers with [chosen], where something is. */
        fun choose(chosen: Path?) {
            if (chosen != null) answer.complete(chosen)
        }

        fun cancel() {
            answer.complete(null)
        }

        /** Opens [place] in the picker: a click on it in the side. */
        fun open(place: FilePlace) {
            browser.history.go(place.path)
            placeCursor = allPlaces.indexOf(place).coerceAtLeast(0)
        }

        /** Files dropped on the picker from the system's file manager: as typing the first one's location. */
        fun dropped(paths: List<String>) = launch { choose(browser.choice.dropped(paths)) }

        /** Whether activating the row at [index] is allowed by git validation (always true for directories or non-save modes). */
        fun canActivate(index: Int): Boolean {
            val isSaveFile = browser.mode == PickerMode.SAVE && browser.shown.getOrNull(index)?.folder == false
            return !isSaveFile || validGitSetup()
        }

        /** Confirms the current choice after validating any enabled git remote URL. */
        suspend fun confirmChoice() {
            if (validGitSetup()) choose(browser.choice.confirm())
        }

        /** A double click on the row at [index]: a folder opens, a file is chosen. */
        fun activate(index: Int) {
            if (!canActivate(index)) return
            moveTo(PickerArea.LIST)
            launch { choose(browser.choice.activate(index)) }
        }
    }

    var asking by mutableStateOf<Asking?>(null)
        private set

    val showing: Boolean get() = asking != null

    private val one = Mutex()

    /** The type chosen as the last answer was given: what a save of a name of more than one type's extension is saved as. */
    var lastType: FileType? = null
        private set

    /** The git setup requested as the last project save was answered; null where git setup was not requested or cancelled. */
    var lastGitSetup: ProjectGitSetup? = null
        private set

    /** The folder the last answer was in, where a picker given nowhere to start opens next. */
    private var lastFolder: Path? = null

    /** Asks [request] in the window, and waits: what is chosen, or null where it is cancelled. */
    suspend fun ask(request: PickerRequest): Path? = one.withLock {
        val at = withContext(io) { FileBrowser.startFolder(request.start, lastFolder) }
        val listed = withContext(io) { runCatching(places).getOrDefault(emptyList()) }
        coroutineScope {
            val now = Asking(request, FileBrowser(request, at, io, os), listed, this)
            asking = now
            try {
                now.answer.await().also { chosen ->
                    chosen?.parent?.let { lastFolder = it }
                    lastType = now.browser.type
                    lastGitSetup = if (chosen != null && request.offerGit && now.setUpGit) {
                        ProjectGitSetup(ProjectGit.remoteUrlOf(now.gitRemote))
                    } else {
                        null
                    }
                }
            } finally {
                asking = null
                coroutineContext.cancelChildren()
            }
        }
    }

    /** Cancels what is being asked, as the window closes. */
    fun cancel() {
        asking?.cancel()
    }

    /** Escape, one step at a time: a rename, then the location typed, then the search, then the picker itself. */
    fun back() {
        val now = asking ?: return
        val browser = now.browser
        when {
            browser.choice.replacing != null -> browser.choice.keep()
            browser.edits.renaming != null -> browser.edits.stopRename()
            now.editingLocation -> now.moveTo(PickerArea.LIST)
            browser.query.isNotEmpty() -> browser.search("")
            else -> now.cancel()
        }
    }

    /** Enter, where the keyboard is: a place opens, a typed location is taken, a row opens, the name saves, a button presses. */
    fun enter() {
        val now = asking ?: return
        val browser = now.browser
        now.launch {
            when {
                browser.choice.replacing != null -> now.choose(browser.choice.replace())
                browser.edits.renaming != null -> browser.edits.commitRename()
                now.area == PickerArea.LOCATION -> {
                    val text = now.locationText
                    now.moveTo(PickerArea.LIST)
                    now.choose(browser.choice.typed(text))
                }
                now.area == PickerArea.PLACES -> now.allPlaces.getOrNull(now.placeCursor)?.let {
                    browser.history.go(it.path)
                    now.moveTo(PickerArea.LIST)
                }
                now.area == PickerArea.BUTTONS -> if (now.button == PickerButton.CANCEL) now.cancel() else now.confirmChoice()
                now.area == PickerArea.NAME || now.area == PickerArea.GIT_REMOTE -> now.confirmChoice()
                browser.cursor >= 0 -> if (now.canActivate(browser.cursor)) now.choose(browser.choice.activate(browser.cursor))
                browser.mode == PickerMode.OPEN -> browser.problem = Language.spoken.pickerSelectFileToOpen()
                else -> now.confirmChoice()
            }
        }
    }

    /** The main button: Open, Save or Choose directory, as asked. */
    fun confirm() {
        val now = asking ?: return
        if (!now.validGitSetup()) return
        now.launch { now.choose(now.browser.choice.confirm()) }
    }

    /** The replace question's answer Replace: the file asked about is chosen. */
    fun replace() {
        val now = asking ?: return
        now.choose(now.browser.choice.replace())
    }

    /** Does [action] in the picker open. */
    fun act(action: PickerAction) {
        val now = asking ?: return
        val browser = now.browser
        val inPlaces = now.area == PickerArea.PLACES
        when (action) {
            PickerAction.UP -> browser.goUp()
            PickerAction.BACK -> browser.history.goBack()
            PickerAction.FORWARD -> browser.history.goForward()
            PickerAction.LOCATION -> now.moveTo(PickerArea.LOCATION)
            PickerAction.REFRESH -> now.launch { browser.refresh() }
            PickerAction.RENAME -> browser.edits.startRename()
            PickerAction.NEW_FOLDER -> now.launch { browser.edits.newFolder() }
            PickerAction.NEXT_AREA -> step(now, 1)
            PickerAction.PREVIOUS_AREA -> step(now, -1)
            PickerAction.ROW_ABOVE -> if (inPlaces) placeBy(now, -1) else rows(now) { browser.move(-1) }
            PickerAction.ROW_BELOW -> if (inPlaces) placeBy(now, 1) else rows(now) { browser.move(1) }
            PickerAction.PAGE_ABOVE -> if (inPlaces) placeBy(now, -PAGE) else rows(now) { browser.move(-PAGE) }
            PickerAction.PAGE_BELOW -> if (inPlaces) placeBy(now, PAGE) else rows(now) { browser.move(PAGE) }
            PickerAction.FIRST_ROW -> if (inPlaces) placeBy(now, -now.allPlaces.size) else rows(now) { browser.move(-browser.shown.size) }
            PickerAction.LAST_ROW -> if (inPlaces) placeBy(now, now.allPlaces.size) else rows(now) { browser.move(browser.shown.size) }
        }
    }

    /**
     * A key pressed while the picker is open, as the keymap writes keys (`Alt+Up`), the keymap's bindings read through
     * [keysFor]: whether the picker took it. The keys a text field edits with stay the field's while it has the keyboard
     * ([typedIn]): Backspace goes up a folder only from the list, the side or an empty search. A letter pressed in the list
     * or the side searches the folder. The keys bound to Apply and Cancel are Enter and Escape here too, and the main
     * button's and the name's underlined letters, held with Alt (Cmd on macOS), press and reach them.
     */
    fun key(pressed: String, keysFor: (String) -> String?): Boolean {
        val now = asking ?: return false
        val browser = now.browser
        val apply = binds(keysFor(MoveCommands.TOOL_APPLY) ?: APPLY_KEYS, pressed)
        val cancel = binds(keysFor(MoveCommands.TOOL_CANCEL) ?: CANCEL_KEYS, pressed)
        if (browser.choice.replacing != null) {
            return true.also { answerReplace(apply || replaceLetter(pressed), cancel) }
        }
        val typing = typedIn(now)
        val action = PickerAction.entries.firstOrNull { binds(keysFor(it.id), pressed) }?.takeIf { !typing || !editsText(pressed, now) }
        val letter = mnemonicOf(now, pressed)
        when {
            cancel -> back()
            apply -> enter()
            action != null -> act(action)
            letter != null -> if (letter == 0) confirm() else now.moveTo(PickerArea.NAME)
            !typing && searches(now, pressed) -> Unit
            now.area == PickerArea.BUTTONS && (pressed == "Left" || pressed == "Right") ->
                now.button = if (pressed == "Left") PickerButton.CANCEL else PickerButton.CONFIRM
            else -> return false
        }
        return true
    }

    /**
     * Whether [pressed] is the picker's: it took it ([key]), or it is kept from everything behind the picker. Only a key
     * that types in the field that has the keyboard is not: a window types nothing for a key press taken from it.
     */
    fun keeps(pressed: String, keysFor: (String) -> String?): Boolean = key(pressed, keysFor) || !types(pressed)

    /** Whether [pressed] may type a character in the picker's field that has the keyboard: with AltGr too, or Option on a Mac. */
    private fun types(pressed: String): Boolean {
        val held = pressed.split("+").dropLast(1).filter(String::isNotEmpty).toSet() - "Shift"
        val typing = held.isEmpty() || held == setOf("Ctrl", "Alt") || (os == HostOs.MAC && held.all { it == "Option" || it == "Alt" })
        return typing && asking?.let(::typedIn) == true
    }

    /** A letter or digit pressed in the list, the side or the location's steps: the search takes it, and the keyboard. */
    private fun searches(now: Asking, pressed: String): Boolean {
        if (pressed.length != 1 || !pressed[0].isLetterOrDigit() || now.area == PickerArea.BUTTONS) return false
        now.browser.search(now.browser.query + pressed.lowercase())
        now.moveTo(PickerArea.SEARCH)
        return true
    }

    /** The replace question answered by a key: Replace by [replaces], Cancel by [keeps]; any other key does nothing. */
    private fun answerReplace(replaces: Boolean, keeps: Boolean) = when {
        keeps -> back()
        replaces -> replace()
        else -> Unit
    }

    /** Which of the labels' underlined letters [pressed] presses, by its place in [Asking.mnemonics]; null for none. */
    private fun mnemonicOf(now: Asking, pressed: String): Int? {
        val modifier = PickerAction.mnemonicModifier(os)
        if (!pressed.startsWith(modifier) || pressed.length != modifier.length + 1) return null
        val letter = pressed.last().uppercaseChar()
        return now.mnemonics.indexOfFirst { (label, at) -> at != null && label[at].uppercaseChar() == letter }.takeIf { it >= 0 }
    }

    /** Whether a text field of the picker has the keyboard: the location typed in, the search, the git remote, the name, a rename. */
    private fun typedIn(now: Asking): Boolean = now.browser.edits.renaming != null ||
        now.area == PickerArea.LOCATION || now.area == PickerArea.SEARCH ||
        now.area == PickerArea.GIT_REMOTE || now.area == PickerArea.NAME

    /**
     * Whether a text field edits with [pressed]: what it types, and Backspace, Delete, Home, End, Left and Right, with
     * Shift or not. The search gives Backspace, Home and End to the list while it is empty, as nothing is there to edit,
     * and the location keeps Up and Down.
     */
    private fun editsText(pressed: String, now: Asking): Boolean {
        val key = pressed.removePrefix("Shift+")
        val emptySearch = now.area == PickerArea.SEARCH && now.browser.query.isEmpty() && now.browser.edits.renaming == null
        return when {
            key.length == 1 -> true
            key in setOf("Left", "Right", "Delete") -> true
            key in setOf("Backspace", "Home", "End") -> !emptySearch
            key in setOf("Up", "Down", "Page Up", "Page Down") -> now.area == PickerArea.LOCATION || now.browser.edits.renaming != null
            else -> false
        }
    }

    private fun step(now: Asking, by: Int) {
        val areas = now.areas
        now.moveTo(areas[(areas.indexOf(now.area) + by).mod(areas.size)])
    }

    private fun placeBy(now: Asking, by: Int) {
        now.placeCursor = (now.placeCursor + by).coerceIn(0, (now.allPlaces.size - 1).coerceAtLeast(0))
    }

    /** Moves in the list; from the location, the name, the git remote or the buttons the keyboard goes to the list first. */
    private fun rows(now: Asking, move: () -> Unit) {
        if (now.area != PickerArea.SEARCH && now.area != PickerArea.NAME && now.area != PickerArea.GIT_REMOTE) now.moveTo(PickerArea.LIST)
        move()
    }

    companion object {
        /** The part of [name] before its extension, as a selection. */
        fun baseOf(name: String): TextRange = TextRange(0, name.lastIndexOf('.').takeIf { it > 0 } ?: name.length)

        /** Rows Page Up and Page Down move. */
        const val PAGE = 12

        /** The name field's label, its underlined letter reaching it. */
        val NAME_LABEL: String get() = Language.spoken.pickerName()

        /** The replace question's answer. */
        val REPLACE: String get() = Language.spoken.pickerReplace()
        private const val REPLACE_LETTER = "R"

        /** Whether [pressed] is the letter that answers the replace question, in English or the language spoken. */
        private fun replaceLetter(pressed: String): Boolean =
            pressed.equals(REPLACE_LETTER, ignoreCase = true) || pressed.equals(REPLACE.take(1), ignoreCase = true)

        private const val APPLY_KEYS = "Enter"
        private const val CANCEL_KEYS = "Escape"
    }
}
