package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tab
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined._3dRotation
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.kernel.math.Vec3
import dittocad.model.document.Datum
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.ProfileDefinition

/**
 * A user-visible action with a stable id, its menu ([category]) and its icon. The command palette, the menu, the
 * selection's actions and key bindings all run the same commands, so each action exists once. [forSelection] marks the
 * actions offered beside a selection.
 */
class Command(
    val id: String,
    val title: String,
    val category: String,
    val icon: ImageVector? = null,
    val forSelection: Boolean = false,
    val available: (Workspace) -> Boolean = { true },
    val run: (Workspace) -> Unit,
)

/** Whether command [id] can run now. */
fun Workspace.available(id: String): Boolean = commands.firstOrNull { it.id == id }?.available?.invoke(this) ?: false

/** The commands every view offers; the palette and the menu list them all, those not available now greyed out. */
object Commands {
    const val NEW_TAB = "document.new-tab"
    const val NEW_PART = "document.new-part"
    const val CLOSE_TAB = "document.close"
    const val OPEN = "document.open"
    const val SAVE = "document.save"
    const val SAVE_AS = "document.save-as"
    const val SETTINGS = "app.settings"
    const val UNDO = "edit.undo"
    const val REDO = "edit.redo"
    const val DELETE = "edit.delete"
    const val SUPPRESS_FEATURE = "feature.suppress"
    const val PALETTE = "view.command-palette"
    const val FRAME_ALL = "view.frame-all"
    const val FRAME_SELECTION = "view.frame-selection"
    const val SHOW_ALL = "view.show-all"
    const val CLEAR_SELECTION = "selection.clear"
    const val BACK = "selection.back"
    const val EDIT_ELEMENT = "element.edit"
    const val NEW_ELEMENT = "element.new"
    const val MAKE_ELEMENT = "element.make"
    const val HIDE = "selection.hide"
    const val ISOLATE = "selection.isolate"
    const val SELECT_FEATURE = "selection.feature"
    const val ADD_BOX = "create.box"
    const val ADD_CYLINDER = "create.cylinder"
    const val CUT_BOX = "create.cut-box"
    const val CUT_CYLINDER = "create.cut-cylinder"
    const val JOIN_BOX = "create.join-box"
    const val ADD_PLANE = "create.plane"
    const val ADD_LINE = "create.line"

    /** The command that turns the view to look from [view]'s direction. */
    fun viewCommand(view: StandardView) = "view.${view.name.lowercase()}"

    private const val FILE = "File"
    private const val EDIT = "Edit"
    private const val VIEW = "View"
    private const val SELECTION = "Selection"
    private const val CREATE = "Create"
    private const val ELEMENT = "Element"

    /** Whether a part is in front and [test] holds for it. */
    private fun Workspace.hasPart(test: (Session) -> Boolean = { true }) = front?.let(test) == true

    /** Whether a part is in front with no sketch open in it, and [test] holds for it: the part's own selection actions. */
    private fun Workspace.onPart(test: (Session) -> Boolean) = hasPart { part -> part.view.sketch.feature == null && test(part) }

    /** The part in front, which a command for a part is only available with. */
    private val Workspace.part: Session get() = checkNotNull(front) { "no part is in front" }

    private fun Session.selectedFeature() = (view.selection as? Selection.Feature)?.id

    private fun Session.selectedElement() = (view.selection as? Selection.Element)?.id

    private fun Session.sketchPicks() = if (view.sketch.feature == null) emptyList() else view.sketch.picked

    /** One step back: a curve half drawn, what is picked in the sketch, its tool, the sketch, the selection, the element open. */
    private fun back(part: Session) {
        val view = part.view
        val sketch = view.sketch
        val editing = view.editing
        when {
            view.reaching != null -> view.reaching = null
            sketch.feature != null && sketch.placed.isNotEmpty() -> sketch.placed = emptyList()
            sketch.feature != null && sketch.picked.isNotEmpty() -> sketch.pick(null, adding = false)
            sketch.feature != null && sketch.tool != SketchTool.SELECT -> sketch.use(SketchTool.SELECT)
            sketch.feature != null -> sketch.open(null)
            view.selection != Selection.Empty -> view.select(Selection.Empty)
            editing != null -> view.enter(part.document.element(editing).parent)
        }
    }

    private fun Session.selectedBodies() = view.bodiesOf(view.selection)

    val STANDARD: List<Command> = listOf(
        Command(NEW_TAB, "New tab", FILE, Icons.Outlined.Tab) { it.openStart() },
        Command(NEW_PART, "New part", FILE, Icons.Outlined.Add) { it.newPart() },
        Command(CLOSE_TAB, "Close tab", FILE, Icons.Outlined.Close) { it.requestClose(it.shown) },
        Command(OPEN, "Open…", FILE, Icons.Outlined.FolderOpen, available = { it.files != null }) {
            checkNotNull(it.files).request(FileRequest.Open)
        },
        Command(SAVE, "Save", FILE, Icons.Outlined.Save, available = { it.files != null && it.hasPart() }) {
            checkNotNull(it.files).request(FileRequest.Save(it.part, ask = false))
        },
        Command(SAVE_AS, "Save as…", FILE, Icons.Outlined.SaveAs, available = { it.files != null && it.hasPart() }) {
            checkNotNull(it.files).request(FileRequest.Save(it.part, ask = true))
        },
        Command(SETTINGS, "Settings", FILE, Icons.Outlined.Settings) { it.openSettings() },
        Command(UNDO, "Undo", EDIT, Icons.AutoMirrored.Outlined.Undo, available = { it.hasPart(Session::canUndo) }) { it.part.undo() },
        Command(REDO, "Redo", EDIT, Icons.AutoMirrored.Outlined.Redo, available = { it.hasPart(Session::canRedo) }) { it.part.redo() },
        Command(
            DELETE,
            "Delete",
            EDIT,
            Icons.Outlined.Delete,
            forSelection = true,
            available = {
                it.hasPart { part ->
                    part.sketchPicks().isNotEmpty() ||
                        (part.view.sketch.feature == null && (part.selectedFeature() != null || part.selectedElement() != null))
                }
            },
        ) { workspace ->
            val part = workspace.part
            val sketch = part.view.sketch
            val open = sketch.feature
            when {
                open != null -> {
                    val picked = sketch.picked
                    part.editSketch(open) { it.without(picked) }
                    sketch.pick(null, adding = false)
                }
                else -> part.selectedElement()?.let(part::deleteElement) ?: part.delete(checkNotNull(part.selectedFeature()))
            }
        },
        Command(
            SUPPRESS_FEATURE,
            "Suppress or apply feature",
            EDIT,
            Icons.Outlined.Block,
            forSelection = true,
            available = { it.onPart { part -> part.selectedFeature() != null } },
        ) { it.part.update(checkNotNull(it.part.selectedFeature())) { feature -> feature.copy(suppressed = !feature.suppressed) } },
        Command(FRAME_ALL, "Frame all", VIEW, Icons.Outlined.FitScreen, available = { it.hasPart() }) { it.part.view.frameAll() },
        Command(
            FRAME_SELECTION,
            "Frame selection",
            VIEW,
            Icons.Outlined.CropFree,
            forSelection = true,
            available = { it.onPart { part -> part.view.selection != Selection.Empty } },
        ) { it.part.view.frameSelection() },
        Command(
            SHOW_ALL,
            "Show all bodies",
            VIEW,
            Icons.Outlined.Visibility,
            available = { it.hasPart { part -> part.view.hidden.isNotEmpty() } },
        ) { it.part.view.showAll() },
        Command(PALETTE, "Command palette", VIEW, Icons.Outlined.Search) { it.paletteOpen = !it.paletteOpen },
        Command(
            CLEAR_SELECTION,
            "Clear selection",
            SELECTION,
            Icons.Outlined.Deselect,
            available = { it.onPart { part -> part.view.selection != Selection.Empty } },
        ) { it.part.view.select(Selection.Empty) },
        Command(
            BACK,
            "Back: stop drawing, clear the selection, finish the sketch, then leave the element",
            SELECTION,
            Icons.AutoMirrored.Outlined.ArrowBack,
            available = {
                it.hasPart { part ->
                    part.view.selection != Selection.Empty || part.view.editing != null ||
                        part.view.sketch.feature != null || part.view.reaching != null
                }
            },
        ) { workspace -> back(workspace.part) },
        Command(
            EDIT_ELEMENT,
            "Edit in place",
            ELEMENT,
            Icons.Outlined.Edit,
            forSelection = true,
            available = { it.onPart { part -> part.selectedElement() != null } },
        ) { it.part.view.enter(it.part.selectedElement()) },
        Command(NEW_ELEMENT, "New element", ELEMENT, Icons.Outlined.Category, available = { it.hasPart() }) { it.part.newElement() },
        Command(
            MAKE_ELEMENT,
            "Make an element of it",
            ELEMENT,
            Icons.Outlined.Category,
            forSelection = true,
            available = { it.onPart { part -> part.selectedFeature() != null && part.view.selection is Selection.Feature } },
        ) { it.part.makeElementOf(checkNotNull(it.part.selectedFeature())) },
        Command(
            HIDE,
            "Hide",
            SELECTION,
            Icons.Outlined.VisibilityOff,
            forSelection = true,
            available = { it.onPart { part -> part.selectedBodies().isNotEmpty() } },
        ) { it.part.selectedBodies().forEach { body -> it.part.view.setHidden(body, true) } },
        Command(
            ISOLATE,
            "Isolate",
            SELECTION,
            Icons.Outlined.CenterFocusStrong,
            forSelection = true,
            available = { it.onPart { part -> part.selectedBodies().isNotEmpty() } },
        ) { it.part.view.isolate(it.part.selectedBodies()) },
        Command(
            SELECT_FEATURE,
            "Select the feature that made it",
            SELECTION,
            Icons.Outlined.AccountTree,
            forSelection = true,
            available = { it.onPart { part -> part.view.selection !is Selection.Feature && featureOf(part.view.selection) != null } },
        ) { it.part.view.select(Selection.Feature(checkNotNull(featureOf(it.part.view.selection)))) },
    ) + Primitive.entries.map { primitive ->
        Command(primitive.id, primitive.title, CREATE, primitive.icon, available = { it.hasPart() }) {
            it.part.add(primitive.base, FeatureDefinition.Extrude(primitive.profile, SIZE, operation = primitive.operation))
        }
    } + listOf(
        Command(ADD_PLANE, "Add construction plane", CREATE, Icons.Outlined.Layers, available = { it.hasPart() }) {
            it.part.add("plane", FeatureDefinition.Construction(Datum.Plane()))
        },
        Command(ADD_LINE, "Add construction line", CREATE, Icons.Outlined.HorizontalRule, available = { it.hasPart() }) {
            it.part.add("line", FeatureDefinition.Construction(Datum.Line()))
        },
    ) + StandardView.entries.map { view ->
        Command(viewCommand(view), "${view.title} view", VIEW, Icons.Outlined._3dRotation, available = { it.hasPart() }) {
            it.part.view.turning = view.direction
        }
    } + SketchCommands.ALL

    /** The menu's groups, in order, a divider between each. */
    val MENU: List<List<String>> = listOf(
        listOf(NEW_TAB, NEW_PART, OPEN, SAVE, SAVE_AS, CLOSE_TAB),
        listOf(UNDO, REDO, DELETE),
        listOf(NEW_ELEMENT, EDIT_ELEMENT, SketchCommands.NEW_SKETCH, SketchCommands.EXTRUDE, BACK),
        listOf(ADD_BOX, ADD_CYLINDER, CUT_CYLINDER, ADD_PLANE, ADD_LINE),
        listOf(FRAME_ALL, SHOW_ALL, PALETTE),
        listOf(SETTINGS),
    )
}

// What a primitive added from a command is drawn at; each size is an expression the user edits from there.
private const val SIZE = "20 mm"
private const val RADIUS = "10 mm"

/** The bodies and volumes a command adds at the origin, each a profile swept along Z. */
private enum class Primitive(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val base: String,
    val profile: ProfileDefinition,
    val operation: Operation,
) {
    BOX(Commands.ADD_BOX, "Add box", Icons.Outlined.CropSquare, "box", ProfileDefinition.Rectangle(SIZE, SIZE), Operation.NewBody),
    CYLINDER(
        Commands.ADD_CYLINDER,
        "Add cylinder",
        Icons.Outlined.RadioButtonUnchecked,
        "cylinder",
        ProfileDefinition.Circle(RADIUS),
        Operation.NewBody,
    ),
    BOX_CUT(
        Commands.CUT_BOX,
        "Cut with a box",
        Icons.Outlined.ContentCut,
        "box cut",
        ProfileDefinition.Rectangle(SIZE, SIZE),
        Operation.Cut(),
    ),
    HOLE(
        Commands.CUT_CYLINDER,
        "Cut with a cylinder",
        Icons.Outlined.ContentCut,
        "hole",
        ProfileDefinition.Circle(RADIUS),
        Operation.Cut(),
    ),
    BOSS(Commands.JOIN_BOX, "Join a box", Icons.Outlined.AddBox, "boss", ProfileDefinition.Rectangle(SIZE, SIZE), Operation.Join()),
}

/** The views a command or the view cube turns to, each by the direction it looks from. */
enum class StandardView(val title: String, val direction: Vec3) {
    FRONT("Front", CubeView(0, -1, 0).direction),
    BACK("Back", CubeView(0, 1, 0).direction),
    RIGHT("Right", CubeView(1, 0, 0).direction),
    LEFT("Left", CubeView(-1, 0, 0).direction),
    TOP("Top", CubeView(0, 0, 1).direction),
    BOTTOM("Bottom", CubeView(0, 0, -1).direction),
    ISOMETRIC("Isometric", CubeView(1, -1, 1).direction),
}

/**
 * Key bindings by command id, every one changeable and none hard-wired into a view. The user's changes are kept in
 * [preferences], each command's keys under `keys.<id>`, empty for a command left without keys.
 */
class Keymap(private val preferences: Preferences = RunPreferences()) {
    private val bindings = mutableStateMapOf<String, String>().apply {
        putAll(DEFAULTS)
        Commands.STANDARD.forEach { command ->
            preferences[key(command.id)]?.let { keys -> if (keys.isEmpty()) remove(command.id) else put(command.id, keys) }
        }
    }

    fun keysFor(command: String): String? = bindings[command]

    fun commandFor(keys: String): String? = bindings.entries.firstOrNull { it.value == keys }?.key

    /** Binds [keys] to [command], taking them from any command that had them. */
    fun bind(command: String, keys: String) {
        commandFor(keys)?.takeIf { it != command }?.let { unbind(it) }
        bindings[command] = keys
        keep(command)
    }

    fun unbind(command: String) {
        bindings -= command
        keep(command)
    }

    /** Puts [command]'s keys back to what they are out of the box, taking them from any command that had them since. */
    fun reset(command: String) {
        val keys = DEFAULTS[command]
        if (keys == null) unbind(command) else bind(command, keys)
    }

    fun isDefault(command: String): Boolean = bindings[command] == DEFAULTS[command]

    private fun keep(command: String) {
        preferences[key(command)] = if (isDefault(command)) null else bindings[command].orEmpty()
    }

    private fun key(command: String) = "keys.$command"

    companion object {
        val DEFAULTS = mapOf(
            Commands.NEW_TAB to "Ctrl+T",
            Commands.NEW_PART to "Ctrl+N",
            Commands.CLOSE_TAB to "Ctrl+W",
            Commands.OPEN to "Ctrl+O",
            Commands.SAVE to "Ctrl+S",
            Commands.SAVE_AS to "Ctrl+Shift+S",
            Commands.SETTINGS to "Ctrl+,",
            Commands.UNDO to "Ctrl+Z",
            Commands.REDO to "Ctrl+Y",
            Commands.DELETE to "Delete",
            Commands.PALETTE to "Ctrl+Space",
            Commands.FRAME_ALL to "F",
            Commands.FRAME_SELECTION to "Shift+F",
            Commands.SHOW_ALL to "Shift+H",
            Commands.BACK to "Escape",
            SketchCommands.toolCommand(SketchTool.SELECT) to "S",
            SketchCommands.toolCommand(SketchTool.LINE) to "L",
            SketchCommands.toolCommand(SketchTool.RECTANGLE) to "R",
            SketchCommands.toolCommand(SketchTool.CIRCLE) to "C",
            SketchCommands.toolCommand(SketchTool.ARC) to "A",
            SketchCommands.constraintCommand(ConstraintKind.DIMENSION) to "D",
            Commands.EDIT_ELEMENT to "Enter",
            Commands.HIDE to "H",
            Commands.ISOLATE to "I",
            Commands.viewCommand(StandardView.FRONT) to "1",
            Commands.viewCommand(StandardView.BACK) to "Ctrl+1",
            Commands.viewCommand(StandardView.RIGHT) to "3",
            Commands.viewCommand(StandardView.LEFT) to "Ctrl+3",
            Commands.viewCommand(StandardView.TOP) to "7",
            Commands.viewCommand(StandardView.BOTTOM) to "Ctrl+7",
            Commands.viewCommand(StandardView.ISOMETRIC) to "0",
        )
    }
}
