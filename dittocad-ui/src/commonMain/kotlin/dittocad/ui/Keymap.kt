package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A scheme of the user's as it was when removed: what [Keymap.restore] puts back. */
class RemovedScheme internal constructor(
    internal val number: Int,
    val name: String,
    internal val bindings: Map<String, String>,
    internal val scopes: Map<String, String>,
    internal val chosen: Boolean,
)

/** A set of key bindings by name: the shipped one, which is read only, or one of the user's own. */
data class KeyScheme(val name: String, val shipped: Boolean)

/**
 * Key bindings by command id, every one changeable and none hard-wired into a view, kept as schemes: the shipped
 * [Standard][STANDARD] scheme, read only, and any number of the user's own under their names. The user's schemes keep
 * only where they differ from Standard, so a key Standard gains later reaches every one that left that command as it
 * was. A shipped scheme is never changed: a change to it goes to a copy ([copy]). Kept in [preferences]: the user's
 * schemes one a line under `keys.schemes`, each as its number and name; each binding of scheme N under `keys.N.<id>`,
 * empty for a command left without keys, and where it acts under `keys.N.scope.<id>` where that is not its own
 * ([KeyScope], report 366); the chosen scheme's number under `keys.scheme`.
 */
class Keymap(private val preferences: Preferences = RunPreferences()) {
    private class Saved(val number: Int, val name: String)

    private val saved = mutableStateListOf<Saved>()
    private var chosen by mutableStateOf<Saved?>(null)
    private val bindings = mutableStateMapOf<String, String>()
    private val scopes = mutableStateMapOf<String, Set<KeyScope>>()
    private val nextNumber get() = (saved.maxOfOrNull { it.number } ?: 0) + 1

    init {
        preferences[SCHEMES]?.lines()?.forEach { line ->
            val number = line.substringBefore('\t').toIntOrNull()
            if (number != null) saved += Saved(number, line.substringAfter('\t'))
        }
        carryOver()
        val number = preferences[CHOSEN]?.toIntOrNull()
        chosen = saved.firstOrNull { it.number == number }
        load()
    }

    /** Every scheme to choose from: the shipped one first, then the user's in the order they were made. */
    val schemes: List<KeyScheme> get() = listOf(KeyScheme(STANDARD, shipped = true)) + saved.map { KeyScheme(it.name, shipped = false) }

    /** The scheme the keys are bound by now. */
    val scheme: KeyScheme get() = chosen?.let { KeyScheme(it.name, shipped = false) } ?: KeyScheme(STANDARD, shipped = true)

    fun keysFor(command: String): String? = bindings[command]

    /** Every command's keys, by command id. */
    val bound: Map<String, String> get() = bindings

    /** Where commands' keys act, by command id, for those a scheme sets apart from the command's own ([scopesOf]). */
    val scoped: Map<String, Set<KeyScope>> get() = scopes

    /** Binds keys by the scheme named [name]. */
    fun choose(name: String) {
        chosen = saved.firstOrNull { it.name == name }
        preferences[CHOSEN] = chosen?.number?.toString()
        load()
    }

    /** A new scheme named [name], with the keys of the scheme chosen now; it is chosen. */
    fun copy(name: String) {
        check(nameProblem(name) == null) { "$name cannot name a scheme" }
        val copy = Saved(nextNumber, name.trim())
        Commands.STANDARD.forEach { command ->
            preferences[key(copy, command.id)] = differenceOf(command.id)
            preferences[scopeKey(copy, command.id)] = scopeDifferenceOf(command.id)
        }
        saved += copy
        keepNames()
        choose(copy.name)
    }

    /** Renames the user's scheme [from] to [to]; a shipped scheme keeps its name. */
    fun rename(from: String, to: String) {
        val scheme = saved.firstOrNull { it.name == from } ?: return
        check(nameProblem(to, renaming = from) == null) { "$to cannot name a scheme" }
        val renamed = Saved(scheme.number, to.trim())
        saved[saved.indexOf(scheme)] = renamed
        if (chosen == scheme) chosen = renamed
        keepNames()
    }

    /**
     * Removes the user's scheme [name]; where it was chosen, Standard is. Returns what [restore] puts back as it was; null
     * where there is no such scheme of the user's, as for a shipped one, which is never removed.
     */
    fun remove(name: String): RemovedScheme? {
        val scheme = saved.firstOrNull { it.name == name } ?: return null
        val kept = Commands.STANDARD.mapNotNull { command -> preferences[key(scheme, command.id)]?.let { command.id to it } }.toMap()
        val keptScopes = Commands.STANDARD.mapNotNull { command ->
            preferences[scopeKey(scheme, command.id)]?.let { command.id to it }
        }.toMap()
        val wasChosen = chosen == scheme
        kept.keys.forEach { command -> preferences[key(scheme, command)] = null }
        keptScopes.keys.forEach { command -> preferences[scopeKey(scheme, command)] = null }
        saved -= scheme
        keepNames()
        if (wasChosen) choose(STANDARD)
        return RemovedScheme(scheme.number, scheme.name, kept, keptScopes, wasChosen)
    }

    /** Puts a scheme [removed] back as it was, chosen if it was; under its name with a mark where that has been taken since. */
    fun restore(removed: RemovedScheme) {
        val name = generateSequence(removed.name) { "$it'" }.first { nameProblem(it) == null }
        val number = removed.number.takeIf { taken -> saved.none { it.number == taken } } ?: nextNumber
        val scheme = Saved(number, name)
        removed.bindings.forEach { (command, keys) -> preferences[key(scheme, command)] = keys }
        removed.scopes.forEach { (command, written) -> preferences[scopeKey(scheme, command)] = written }
        saved += scheme
        keepNames()
        if (removed.chosen) choose(name)
    }

    /** Binds [keys] to [command], taking them from any command that had them where it acts; only in a scheme of the user's. */
    fun bind(command: String, keys: String) {
        editable()
        holderOf(keys, scopesOf(command), command)?.let { unbind(it) }
        bindings[command] = keys
        keep(command)
    }

    /** Makes [command]'s keys act in [chosen], at least one, taking them from any command that had them there. */
    fun scope(command: String, chosen: Set<KeyScope>) {
        require(chosen.isNotEmpty()) { "keys act somewhere" }
        editable()
        scopes[command] = chosen
        bindings[command]?.let { keys -> holderOf(keys, chosen, command)?.let { unbind(it) } }
        preferences[scopeKey(editing(), command)] = scopeDifferenceOf(command)
    }

    fun unbind(command: String) {
        editable()
        bindings -= command
        keep(command)
    }

    fun isDefault(command: String): Boolean = bindings[command] == DEFAULTS[command] && scopesOf(command) == defaultScopesOf(command)

    private fun editable() = check(chosen != null) { "$STANDARD is shipped and kept as it is: changes go to a copy" }

    private fun editing(): Saved = checkNotNull(chosen)

    private fun load() {
        bindings.clear()
        bindings.putAll(DEFAULTS)
        scopes.clear()
        val scheme = chosen ?: return
        Commands.STANDARD.forEach { command ->
            when (val keys = preferences[key(scheme, command.id)]) {
                null -> Unit
                "" -> bindings.remove(command.id)
                else -> bindings[command.id] = keys
            }
            preferences[scopeKey(scheme, command.id)]?.let(KeyScope::read)?.let { scopes[command.id] = it }
        }
    }

    /** What the chosen scheme keeps for [command]'s keys: nothing where they are Standard's, empty for no keys. */
    private fun differenceOf(command: String): String? = if (bindings[command] == DEFAULTS[command]) null else bindings[command].orEmpty()

    /** What the chosen scheme keeps for where [command]'s keys act: nothing where it is the command's own. */
    private fun scopeDifferenceOf(command: String): String? =
        scopesOf(command).takeIf { it != defaultScopesOf(command) }?.let(KeyScope::written)

    private fun keep(command: String) {
        preferences[key(chosen ?: return, command)] = differenceOf(command)
    }

    private fun keepNames() {
        preferences[SCHEMES] = saved.joinToString("\n") { "${it.number}\t${it.name}" }.ifEmpty { null }
    }

    private fun key(scheme: Saved, command: String) = "keys.${scheme.number}.$command"

    private fun scopeKey(scheme: Saved, command: String) = "keys.${scheme.number}.scope.$command"

    /** Keys changed before there were schemes, kept under `keys.<id>`, become the user's scheme [CARRIED], chosen. */
    private fun carryOver() {
        val changed = Commands.STANDARD.mapNotNull { command -> preferences["keys.${command.id}"]?.let { command.id to it } }
        if (changed.isEmpty()) return
        val name = generateSequence(CARRIED) { "$it'" }.first { name -> saved.none { it.name == name } }
        val scheme = Saved(nextNumber, name)
        changed.forEach { (command, keys) ->
            preferences[key(scheme, command)] = keys
            preferences["keys.$command"] = null
        }
        saved += scheme
        keepNames()
        preferences[CHOSEN] = scheme.number.toString()
    }

    companion object {
        val STANDARD: String get() = Language.spoken.standard()

        /** The name the keys changed before there were schemes are kept under. */
        val CARRIED: String get() = Language.spoken.myKeys()
        private const val SCHEMES = "keys.schemes"
        private const val CHOSEN = "keys.scheme"

        /** The commands whose keys act while held, not as pressed: a modifier alone may be their keys. */
        val HELD = setOf(Commands.PEEK)

        val DEFAULTS = mapOf(
            Commands.NEW_TAB to "Ctrl+T",
            Commands.NEW_DOCUMENT to "Ctrl+N",
            Commands.CLOSE_TAB to "Ctrl+W",
            Commands.OPEN to "Ctrl+O",
            Commands.SAVE to "Ctrl+S",
            Commands.SAVE_AS to "Ctrl+Shift+S",
            Commands.SEND_TO_SLICER to "Ctrl+P",
            Commands.SETTINGS to "Ctrl+,",
            ElementsSearchCommands.FIND_ELEMENTS to "Ctrl+F",
            ReportCommands.REPORT_BUG to "F12",
            Commands.UNDO to "Ctrl+Z",
            Commands.REDO to "Ctrl+Y",
            Commands.DELETE to Language.spoken.delete(),
            Commands.SELECT_ALL to "Ctrl+A",
            Commands.DUPLICATE to "Ctrl+D",
            Commands.ROW_UP to "Up",
            Commands.ROW_DOWN to Language.spoken.down(),
            Commands.COPY to "Ctrl+C",
            Commands.PASTE to "Ctrl+V",
            PASTE_AS_COPY to "Ctrl+Shift+V",
            Commands.PALETTE to "Ctrl+Space",
            Commands.PEEK to Language.spoken.ctrl(),
            Commands.FRAME_ALL to "F",
            Commands.FRAME_SELECTION to "Shift+F",
            Commands.SHOW_ALL to "Shift+H",
            Commands.BACK to Language.spoken.escape(),
            MoveCommands.MOVE to "M",
            MoveCommands.ROTATE to "R",
            MoveCommands.SCALE to "S",
            MoveCommands.TOOL_APPLY to Language.spoken.enter(),
            MoveCommands.TOOL_CANCEL to Language.spoken.escape(),
            MoveCommands.TOOL_HANDLE to Language.spoken.space(),
            // Back and forward through what was selected and opened, as JetBrains' IDEs go (owner report 585).
            Commands.PREVIOUS to "Ctrl+Alt+Left",
            Commands.NEXT to "Ctrl+Alt+Right",
            TabCommands.NEXT_TAB to "Ctrl+Tab",
            TabCommands.PREVIOUS_TAB to "Ctrl+Shift+Tab",
            SketchCommands.EXTRUDE to "E",
            Commands.ADD_PLANE to "P",
            Commands.ADD_LINE to "L",
            Commands.ADD_POINT to "O",
            SketchCommands.toolCommand(SketchTool.SELECT) to "S",
            SketchCommands.toolCommand(SketchTool.LINE) to "L",
            SketchCommands.toolCommand(SketchTool.RECTANGLE) to "R",
            SketchCommands.toolCommand(SketchTool.CIRCLE) to "C",
            SketchCommands.toolCommand(SketchTool.ARC) to "A",
            SketchCommands.toolCommand(SketchTool.TANGENT_ARC) to "Shift+A",
            SketchCommands.toolCommand(SketchTool.TRIM) to "T",
            SketchCommands.toolCommand(SketchTool.USE_EDGE) to "U",
            SketchCommands.CONSTRUCTION to "X",
            SketchCommands.DRAW_3D to "3",
            SketchCommands.LOOK_AT_PLANE to "Ctrl+8",
            SketchCommands.constraintCommand(ConstraintKind.DIMENSION) to "D",
            SketchCommands.LINEAR_PATTERN to "P",
            SketchCommands.CIRCULAR_PATTERN to "Shift+P",
            Commands.EDIT_ELEMENT to Language.spoken.enter(),
            Commands.GROUP to "Ctrl+G",
            LOCK to "Ctrl+L",
            // Ungroup is Ctrl+Shift+G, as Ctrl+G groups (owner, 2026-11-20); Unlink, which breaks links, takes Ctrl+Alt+G.
            Commands.UNGROUP to "Ctrl+Shift+G",
            Commands.UNLINK to "Ctrl+Alt+G",
            RowCommands.MOVE_UP to "Alt+Up",
            RowCommands.MOVE_DOWN to "Alt+Down",
            Commands.RENAME to "F2",
            // As code editors fold: Ctrl+- and Ctrl++ (on the = key) the rows picked, with Shift every row.
            Commands.FOLD to "Ctrl+-",
            Commands.UNFOLD to "Ctrl+=",
            Commands.FOLD_ALL to "Ctrl+Shift+-",
            Commands.UNFOLD_ALL to "Ctrl+Shift+=",
            Commands.HIDE to "H",
            Commands.ISOLATE to "I",
            Commands.viewCommand(StandardView.FRONT) to Language.spoken.num1(),
            Commands.viewCommand(StandardView.BACK) to Language.spoken.ctrlNum1(),
            Commands.viewCommand(StandardView.RIGHT) to Language.spoken.num3(),
            Commands.viewCommand(StandardView.LEFT) to Language.spoken.ctrlNum3(),
            Commands.viewCommand(StandardView.TOP) to Language.spoken.num7(),
            Commands.viewCommand(StandardView.BOTTOM) to Language.spoken.ctrlNum7(),
            Commands.viewCommand(StandardView.ISOMETRIC) to Language.spoken.num0(),
        ) + SelectionGroups.KEYS + FilePickerCommands.DEFAULTS + ReportMarkupCommands.DEFAULTS
    }
}

/** Why [name] cannot name a new or renamed scheme, or null where it can: the user's schemes each have their own name. */
fun Keymap.nameProblem(name: String, renaming: String? = null): String? {
    val wanted = name.trim()
    val taken = schemes.firstOrNull { it.name.equals(wanted, ignoreCase = true) && it.name != renaming }
    return when {
        wanted.isEmpty() -> Language.spoken.aNameIsNeeded()
        taken != null -> Language.spoken.isTaken(taken.name)
        else -> null
    }
}

/** Puts [command]'s keys back to Standard's, where the command acts, taking them from any command that had them since. */
fun Keymap.reset(command: String) {
    scope(command, defaultScopesOf(command))
    val keys = Keymap.DEFAULTS[command]
    if (keys == null) unbind(command) else bind(command, keys)
}

/**
 * Where [command]'s keys act unless a scheme says otherwise: a sketch's own commands in a sketch, the move tool's while
 * it is open, Move while something it moves is picked, Rotate and Scale while something they turn or grow is picked, any other everywhere.
 */
fun defaultScopesOf(command: String): Set<KeyScope> = when (command) {
    in SketchCommands.IN_SKETCH -> setOf(KeyScope.SKETCH)
    in IN_MOVE_TOOL -> setOf(KeyScope.MOVE_TOOL)
    in FilePickerCommands.IDS -> setOf(KeyScope.FILE_PICKER)
    in ReportMarkupCommands.IDS -> setOf(KeyScope.BUG_REPORT)
    MoveCommands.MOVE -> setOf(KeyScope.MOVABLE_PICKED)
    Commands.PEEK -> setOf(KeyScope.MOVE_TOOL)
    MoveCommands.ROTATE, MoveCommands.SCALE -> setOf(KeyScope.ROTATABLE_PICKED)
    else -> setOf(KeyScope.ALL)
}

/** The commands whose keys act only while the move tool is open, over the same keys' elsewhere: applying, cancelling, switching. */
private val IN_MOVE_TOOL = setOf(MoveCommands.TOOL_APPLY, MoveCommands.TOOL_CANCEL, MoveCommands.TOOL_HANDLE)
