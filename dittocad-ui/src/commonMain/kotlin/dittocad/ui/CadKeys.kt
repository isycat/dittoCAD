package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyCodes
import toolkit.appshell.keys.KeyContext
import toolkit.appshell.keys.KeyDeclaration
import toolkit.appshell.keys.Keymap
import toolkit.ui.feedbackKey

/**
 * dittoCAD's keys in the host's keymap: each command a key of dittoCAD's own ([CONTEXT]), its keys starting as
 * [DEFAULTS] has them and acting where [defaultScopesOf] says until the user makes them act elsewhere, in any of dittoCAD's
 * scopes ([KeyScope], report 366). The user's schemes and changes are the host keymap's file, kept in [preferences] under
 * `keymap`, read and written as every program of the host reads and writes its keymap.
 */
class CadKeys(
    /** The host's keymap the keys are bound in: its schemes, and the chords of each key ([declarations]). */
    val keymap: Keymap<com.isycat.editormodule.Command>,
) {
    /**
     * A keymap of its own, kept in [preferences], where dittoCAD's workspace is made before the host's window, as a test
     * makes it: the host's commands and dittoCAD's, which the host's window then keys by too ([HostSettings]'s madeKeymap).
     */
    constructor(preferences: Preferences = RunPreferences()) : this(
        Keymap(
            com.isycat.editormodule.Command.STANDARD,
            { preferences[FILE] },
            { preferences[FILE] = it },
            scopes = (com.isycat.editormodule.host.EditorProgram.SCOPES + KeyScope.entries.map { it.host }).distinct(),
            standard = HOST_STANDARD,
        ),
    )

    private var made by mutableStateOf<Pair<List<Command>, Declared>?>(null)

    private class Declared(val all: List<KeyDeclaration>) {
        val byId = all.associateBy { it.id }
    }

    private val declared: Declared
        get() {
            val commands = Commands.STANDARD
            return made?.takeIf { it.first === commands }?.second
                ?: Declared(commands.filter { it.id !in HOST_RUNS }.map(::declarationOf)).also { made = commands to it }
        }

    /** Every command's key, as the host's keymap and its keyboard page know them. */
    val declarations: List<KeyDeclaration>
        get() = if (keymap.chords(upright).isEmpty()) declared.all else declared.all + upright

    private val upright by lazy {
        val level = declared.byId.getValue(SketchCommands.constraintCommand(ConstraintKind.HORIZONTAL))
        KeyDeclaration(
            SketchCommands.constraintCommand(ConstraintKind.VERTICAL),
            level.title,
            level.explains,
            level.context,
            emptyList(),
            scopes = level.scopes,
            heading = level.heading,
        )
    }

    /** [command]'s key, or null for an id no command has. */
    fun declarationOf(command: String): KeyDeclaration? = declared.byId[command] ?: upright.takeIf { it.id == command }

    /** The chords that run [command] now, the first the one menus show. */
    fun chordsFor(command: String): List<KeyChord> =
        HOST_RUNS[command]?.let(keymap::chords) ?: declarationOf(command)?.let(keymap::chords).orEmpty()

    /** [command]'s keys as menus write them, several apart by [KEYS_OR]; null for a command with none. */
    fun keysFor(command: String): String? = chordsFor(command).takeIf { it.isNotEmpty() }?.joinToString(KEYS_OR, transform = ::keysText)

    /** The host's keys that take the keyboard round the parts of the window. */
    val betweenAreas: List<KeyChord> get() = BETWEEN_AREAS.flatMap(keymap::chords)

    /** Every command's keys that has any, by command id, as [keysFor] writes them. */
    val bound: Map<String, String> get() = declarations.mapNotNull { declaration ->
        keysFor(declaration.id)?.let { declaration.id to it }
    }.toMap()

    /** Where [command]'s keys act: as the scheme says, else where they start ([defaultScopesOf]). */
    fun scopesOf(command: String): Set<KeyScope> =
        declarationOf(command)?.let { declaration -> keymap.scopesOf(declaration).mapNotNull(KeyScope::of).toSet() }
            ?: defaultScopesOf(command)

    /** The command [keys] run where the scopes [on] are, the most particular scope's first; null for keys none runs there. */
    fun commandFor(keys: String, on: Set<KeyScope> = KeyScope.entries.toSet()): String? {
        val chord = chordOf(keys) ?: return null
        return declarations
            .filter { chord in keymap.chords(it) }
            .mapNotNull { declaration ->
                scopesOf(declaration.id).filter(on::contains).minOfOrNull { it.ordinal }?.let { declaration to it }
            }
            .minByOrNull { it.second }
            ?.first?.let { if (it == upright) SketchCommands.constraintCommand(ConstraintKind.HORIZONTAL) else it.id }
    }

    /** Binds [keys] to [command] alone, taking them from any command that had them where it acts. */
    fun bind(command: String, keys: String) {
        val declaration = declarationOf(command) ?: return
        keymap.assign(declaration, checkNotNull(chordOf(keys)) { "$keys are no keys" }, declarations)
    }

    /** Leaves [command] with no keys. */
    fun unbind(command: String) {
        declarationOf(command)?.let(keymap::clear)
    }

    /** Makes [command]'s keys act in [chosen], at least one, taking them from any command that had them there. */
    fun scope(command: String, chosen: Set<KeyScope>) {
        val declaration = declarationOf(command) ?: return
        keymap.scope(declaration, chosen.mapTo(LinkedHashSet()) { it.host }, declarations)
    }

    /** Puts [command]'s keys and where they act back to how they start. */
    fun reset(command: String) {
        declarationOf(command)?.let(keymap::reset)
    }

    /** Whether [command]'s keys and where they act are as they start. */
    fun isDefault(command: String): Boolean = declarationOf(command)?.let { !keymap.isChanged(it) } ?: true

    companion object {
        /** dittoCAD's keys' own place in the host's keymap: `dittocad/<command id>`. */
        val CONTEXT = KeyContext("dittocad", "dittoCAD")

        private const val FILE = "keymap"

        /**
         * dittoCAD's commands the host runs itself, the same, by its own commands: bound once, the host's, and never a
         * second key on the keyboard page that would do nothing ([chordsFor] gives the host's keys).
         */
        val HOST_RUNS: Map<String, com.isycat.editormodule.Command> = mapOf(
            Commands.NEW_DOCUMENT to com.isycat.editormodule.Command.NEW,
            Commands.OPEN to com.isycat.editormodule.Command.OPEN,
            Commands.SAVE to com.isycat.editormodule.Command.SAVE,
            Commands.SAVE_AS to com.isycat.editormodule.Command.SAVE_AS,
            Commands.CLOSE_TAB to com.isycat.editormodule.Command.CLOSE_TAB,
            Commands.SETTINGS to com.isycat.editormodule.Command.PREFERENCES,
        )

        /**
         * The host's commands that take no keys in dittoCAD's standard scheme: stepping along the tab bar, whose Ctrl+Tab
         * and Ctrl+Alt+Right are dittoCAD's tab used before and selection forward (report 585), which the host would run
         * first.
         */
        private val UNBOUND_HOST_COMMANDS = listOf(com.isycat.editormodule.Command.NEXT_TAB, com.isycat.editormodule.Command.PREVIOUS_TAB)

        private val BETWEEN_AREAS = listOf(com.isycat.editormodule.Command.NEXT_AREA, com.isycat.editormodule.Command.PREVIOUS_AREA)

        /** The host's commands' keys in dittoCAD's standard scheme: its next and previous tab take none of dittoCAD's. */
        val HOST_STANDARD: Map<String, List<KeyChord>> = UNBOUND_HOST_COMMANDS.associate { it.id to emptyList() }

        /** The commands whose keys act while held, not as pressed: a modifier alone may be their keys. */
        val HELD = setOf(Commands.PEEK)

        val DEFAULTS = mapOf(
            Commands.NEW_TAB to "Ctrl+T",
            Commands.SEND_TO_SLICER to "Ctrl+P",
            ElementsSearchCommands.FIND_ELEMENTS to "Ctrl+F",
            ReportCommands.REPORT_BUG to feedbackKey.toString(),
            Commands.UNDO to "Ctrl+Z",
            Commands.REDO to "Ctrl+Y",
            Commands.DELETE to "Delete",
            Commands.SELECT_ALL to "Ctrl+A",
            Commands.DUPLICATE to "Ctrl+D",
            Commands.ROW_UP to "Up",
            Commands.ROW_DOWN to "Down",
            RowCommands.ROW_IN to "Right",
            RowCommands.ROW_OUT to "Left",
            Commands.COPY to "Ctrl+C",
            Commands.PASTE to "Ctrl+V",
            PASTE_AS_COPY to "Ctrl+Shift+V",
            Commands.PEEK to "Ctrl",
            Commands.FRAME_ALL to "F",
            Commands.FRAME_SELECTION to "Shift+F",
            Commands.SHOW_ALL to "Shift+H",
            Commands.BACK to "Escape",
            MoveCommands.MOVE to "M",
            MoveCommands.ROTATE to "R",
            MoveCommands.SCALE to "S",
            ImageCommands.SCALE_BY_DIMENSION to "S",
            MoveCommands.TOOL_APPLY to "Enter",
            MoveCommands.TOOL_CANCEL to "Escape",
            MoveCommands.TOOL_HANDLE to "Space",
            // Back and forward through what was selected and opened, as JetBrains' IDEs go (regression case 585).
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
            // F and Shift+F frame the view, T alone trims.
            SketchCommands.toolCommand(SketchTool.FILLET) to "Shift+T",
            SketchCommands.toolCommand(SketchTool.USE_EDGE) to "U",
            SketchCommands.CONSTRUCTION to "X",
            SketchCommands.DRAW_3D to "3",
            SketchCommands.constraintCommand(ConstraintKind.DIMENSION) to "D",
            SketchCommands.LINEAR_PATTERN to "P",
            SketchCommands.CIRCULAR_PATTERN to "Shift+P",
            Commands.EDIT_ELEMENT to "Enter",
            Commands.GROUP to "Ctrl+G",
            LOCK to "Ctrl+L",
            // Ungroup is Ctrl+Shift+G, as Ctrl+G groups; Unlink, which breaks links, takes Ctrl+Alt+G.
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
            Commands.viewCommand(StandardView.FRONT) to "Num 1",
            Commands.viewCommand(StandardView.BACK) to "Ctrl+Num 1",
            Commands.viewCommand(StandardView.RIGHT) to "Num 3",
            Commands.viewCommand(StandardView.LEFT) to "Ctrl+Num 3",
            Commands.viewCommand(StandardView.TOP) to "Num 7",
            Commands.viewCommand(StandardView.BOTTOM) to "Ctrl+Num 7",
            Commands.viewCommand(StandardView.ISOMETRIC) to "Num 0",
        ) + SelectionGroups.KEYS
    }
}

/** The first of [command]'s keys as keys pressed are written ([keysOf]), to compare with them; null for a command with none. */
fun CadKeys.writtenFor(command: String): String? = chordsFor(command).firstOrNull()?.let(::keysWritten)

/** [command] as a key of dittoCAD's: its keys from [CadKeys.DEFAULTS], acting first where it starts, and in any scope chosen. */
private fun declarationOf(command: Command): KeyDeclaration {
    val starts = defaultScopesOf(command.id)
    return KeyDeclaration(
        command.id,
        command.title,
        explainsOf(command.id),
        CadKeys.CONTEXT,
        CadKeys.DEFAULTS[command.id]?.let(::keysIn).orEmpty().mapNotNull(::chordOf),
        scopes = (starts + KeyScope.entries).map { it.host }.distinct(),
        // The keyboard page lists each command under its menu, as the menus do.
        heading = command.category,
    )
}

/**
 * The chord [keys] write, as the keymap writes keys (`Ctrl+Shift+S`, `Num 1`), macOS's names for the same keys read
 * too (`Cmd+S`); a modifier alone (`Ctrl`) is a key of a command held ([CadKeys.HELD]). Null for none.
 */
fun chordOf(keys: String): KeyChord? {
    val written = keys.trim().replace("Cmd+", "Ctrl+").replace("Option+", "Alt+")
    return MODIFIERS[written]?.let(::KeyChord) ?: KeyChord.parse(written)
}

/** How menus show [chord]: as the host's keymap shows it on this system, in the language in use, a modifier alone by its name. */
fun keysText(chord: KeyChord): String = modifierName(chord) ?: chord.text(HOST_OS == HostOs.MAC)

/** How [chord] is written to be read back ([chordOf]): the same on every system and in every language. */
fun keysWritten(chord: KeyChord): String = modifierName(chord) ?: chord.toString()

private fun modifierName(chord: KeyChord): String? = MODIFIERS.entries.firstOrNull {
    it.value == chord.key && chord == KeyChord(it.value)
}?.key

private val MODIFIERS = mapOf("Ctrl" to KeyCodes.CONTROL, "Shift" to KeyCodes.SHIFT, "Alt" to KeyCodes.ALT)

/**
 * Where [command]'s keys act unless a scheme says otherwise: a sketch's own commands in a sketch, the move tool's while
 * it is open, Move while something it moves is picked, Rotate and Scale while something they turn or grow is picked, any other everywhere.
 */
fun defaultScopesOf(command: String): Set<KeyScope> = when (command) {
    in SketchCommands.IN_SKETCH -> setOf(KeyScope.SKETCH)
    in IN_MOVE_TOOL -> setOf(KeyScope.MOVE_TOOL)
    MoveCommands.MOVE -> setOf(KeyScope.MOVABLE_PICKED)
    Commands.PEEK -> setOf(KeyScope.MOVE_TOOL)
    ImageCommands.SCALE_BY_DIMENSION -> setOf(KeyScope.IMAGE_PICKED)
    MoveCommands.ROTATE, MoveCommands.SCALE -> setOf(KeyScope.ROTATABLE_PICKED)
    else -> setOf(KeyScope.ALL)
}

/** The commands whose keys act only while the move tool is open, over the same keys' elsewhere: applying, cancelling, switching. */
private val IN_MOVE_TOOL = setOf(MoveCommands.TOOL_APPLY, MoveCommands.TOOL_CANCEL, MoveCommands.TOOL_HANDLE)

/** What stands between a command's several keys, as written in the keymap: `F5, Ctrl+R`. */
const val KEYS_OR = ", "

/** The keys a binding holds: one, or several written apart by [KEYS_OR]. */
fun keysIn(binding: String): List<String> = binding.split(KEYS_OR)
