package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.Details
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.Hexagon
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Rotate90DegreesCcw
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined._3dRotation
import androidx.compose.ui.graphics.vector.ImageVector
import com.isycat.compose.ditto.BarFill
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.DraftFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.sphere
import dittocad.model.evaluation.DatumGeometry
import dittocad.ui.l10n.Strings
import toolkit.appshell.InterfaceSettings
import kotlin.reflect.KClass

/**
 * A user-visible action with a stable id, its menu ([category]) and its icon. The command palette, the menu, the
 * selection's actions and key bindings all run the same commands, so each action exists once. [forSelection] marks the
 * actions offered beside a selection, in its right-click menu and, unless [inBar] is false, its action bar, wherever
 * [offeredFor] says what is picked is what the action is for (docs/ux-standards.md §14). One that does one thing or its
 * opposite by what it acts on, as hide and show, is named and drawn by what it does now through [looks]; its [title]
 * and [icon] name it where nothing is acted on, as among the keys.
 */
class Command(
    val id: String,
    val title: String,
    val category: String,
    val icon: ImageVector? = null,
    val forSelection: Boolean = false,
    val available: (Workspace) -> Boolean = { true },
    val looks: (Workspace) -> Look? = { null },
    val inBar: Boolean = true,
    /** What the selection's bar and menu call it, where it offers there more than its own name says: Fillet, a chamfer too. */
    val offeredAs: String? = null,
    val offeredFor: (Workspace) -> Boolean = { true },
    /** Whether what is picked now is enough for it to act on at once; a tool that waits for its picks is available without. */
    val onPicks: (Workspace) -> Boolean = available,
    /** What it acts on, said where its key is pressed with nothing of it picked: "a volume, a face or two points". */
    val needs: String? = null,
    /** What it takes, as the window opens it with and an MCP client calls it with ([ToolInput]). */
    val inputs: List<ToolInput> = emptyList(),
    /** What it makes, as it starts: its values ([values]) are the tool's too, each starting where this has it. */
    val makes: FeatureDefinition? = null,
    val run: (Workspace) -> Unit,
)

/** Whether [this] is offered in the selection's right-click menu in [workspace] now. */
fun Command.inMenu(workspace: Workspace): Boolean = forSelection && actsOnPicks(workspace) && available(workspace) && offeredFor(workspace)

/**
 * Whether [this] may act on what is picked in [workspace] now. Looked at whole, the document's edges and vertices are
 * picked to measure and place by (report 592): what edits a part acts on them only inside it, so only the view's
 * commands act on them there.
 */
fun Command.actsOnPicks(workspace: Workspace): Boolean {
    val view = workspace.front?.view ?: return true
    // A part's face picked with them, as Pattern parts takes a part and an edge to repeat it along, is the document's to act on.
    val lines = view.selection.let { it is Selection.Edges || it is Selection.Vertices }
    return view.inPart || !forSelection || !lines || category == Commands.VIEW
}

/**
 * Whether [this] is offered in the selection's action bar in [workspace] now: its tools, and what every selection can do
 * ([Commands.FOR_ANY_SELECTION]) only where the person wants buttons for that too ([InterfaceSettings.actionBar]).
 */
fun Command.onBar(workspace: Workspace): Boolean =
    (if (id in Commands.FOR_ANY_SELECTION) workspace.interfaceSettings.actionBar == BarFill.Clicky else inBar) && inMenu(workspace)

/** What suppressing a feature is called: it stays defined, and the model is made as if it were not there. */
val SUPPRESS: String get() = Language.spoken.suppress()

/** What undoing a suppression is called: the element acts on the model again. Never "Apply", which is an open tool's. */
val UNSUPPRESS: String get() = Language.spoken.unsuppress()

/** What makes an open tool's work one edit. */
val APPLY: String get() = Language.spoken.apply()

/** What takes back all an open tool did. */
val CANCEL: String get() = Language.spoken.cancel()

/** Whether what is picked now is enough for command [id] to act at once. */
fun Workspace.runsOnPicks(id: String): Boolean = commandsById[id]?.onPicks?.invoke(this) ?: false

/** Whether the command [id] can be chosen now, to act at once or to wait for its picks. */
fun Workspace.available(id: String): Boolean = commandsById[id]?.let { it.actsOnPicks(this) && it.available(this) } ?: false

/** The commands every view offers; the palette lists those that can run now. */
object Commands {
    const val NEW_TAB = "document.new-tab"
    const val NEW_DOCUMENT = "document.new"
    const val ADD_PART = "part.add"
    const val CLOSE_TAB = "document.close"
    const val OPEN = "document.open"
    const val IMPORT_DOCUMENT = "document.import-document"
    const val IMPORT_IMAGE = "document.import-image"
    const val REFRESH_IMPORTS = "document.refresh-imports"
    const val OPEN_IMPORTED = "document.open-imported"
    const val SAVE = "document.save"
    const val SAVE_AS = "document.save-as"
    const val EXPORT = "document.export"
    const val SEND_TO_SLICER = "document.send-to-slicer"
    const val EXPORT_MESH = "document.export-mesh"
    const val SETTINGS = "app.settings"
    const val UNDO = "edit.undo"
    const val REDO = "edit.redo"
    const val DELETE = "edit.delete"
    const val DISSOLVE = "edit.dissolve"
    const val COPY = "edit.copy"
    const val SELECT_ALL = "edit.select-all"
    const val DUPLICATE = "edit.duplicate"
    const val ROW_UP = "selection.row-up"
    const val ROW_DOWN = "selection.row-down"
    const val PASTE = "edit.paste"
    const val SUPPRESS_FEATURE = "feature.suppress"
    const val UNSUPPRESS_FEATURES = "feature.unsuppress"
    const val FRAME_ALL = "view.frame-all"

    /** Held, draws the volumes a tool open acts on as they were before it, to pick what it took away (report 648). */
    const val PEEK = "view.peek-under"
    const val FRAME_SELECTION = "view.frame-selection"
    const val SHOW_ALL = "view.show-all"
    const val CLEAR_SELECTION = "selection.clear"
    const val BACK = "selection.back"
    const val PREVIOUS = "selection.previous"
    const val NEXT = "selection.next"
    const val EDIT_ELEMENT = "element.edit"
    const val NEW_ELEMENT = "element.new"
    const val GROUP = "element.group"
    const val UNGROUP = "element.ungroup"
    const val SEPARATE = "feature.separate"
    const val CLONE_FOR_EACH = "feature.clone-for-each"
    const val RENAME = "selection.rename"
    const val HIDE = "selection.hide"
    const val ISOLATE = "selection.isolate"
    const val SELECT_FEATURE = "selection.feature"
    const val FILLET = "feature.fillet"
    const val CHAMFER = "feature.chamfer"
    const val SHELL = "feature.shell"
    const val DRAFT = "feature.draft"
    const val PATTERN = "feature.pattern"
    const val CUT = "feature.cut"
    const val CUTTING_PLANE = "feature.cutting-plane"
    const val PLAIN_PLANE = "feature.plain-plane"
    const val KEEP_TOGETHER = "pieces.keep-together"
    const val CUT_WITH_FACE = "feature.cut-with-face"

    /** Move face: Move itself, with faces picked, one command and one key for whatever is picked (regression case 649). */
    const val PRESS_PULL = MoveCommands.MOVE
    const val TURN_FACE = "feature.turn-face"
    const val MAKE_PARALLEL = "constraint.parallel"
    const val LINK_DISTANCE = "constraint.distance"
    const val MAKE_COINCIDENT = "constraint.coincident"
    const val MAKE_CONCENTRIC = "constraint.concentric"
    const val MAKE_TANGENT = "constraint.tangent"
    const val JOIN = "joint.make"
    const val ADD_STOPS = "joint.stops"
    const val DRAG_THROUGH = "joint.drag-through"
    const val MIRROR = "feature.mirror"
    const val ADD_BOX = "create.box"
    const val ADD_CYLINDER = "create.cylinder"
    const val ADD_PRISM = "create.prism"
    const val ADD_SPHERE = "create.sphere"
    const val ADD_CODE = "create.code"
    const val FOLD = "element.fold"
    const val UNFOLD = "element.unfold"
    const val FOLD_ALL = "element.fold-all"
    const val UNFOLD_ALL = "element.unfold-all"
    const val CUT_BOX = "create.cut-box"
    const val ADD_TO_BOX = "create.add-box"
    const val ADD_PLANE = "create.plane"
    const val ADD_LINE = "create.line"
    const val ADD_POINT = "create.point"
    const val POINT_AT_CORNER = "create.point-at-corner"
    const val POINT_AT_CENTRE = "create.point-at-centre"
    const val POINT_AT_MIDPOINT = "create.point-at-midpoint"
    const val POINT_AT_CENTROID = "create.point-at-centroid"
    const val PLANE_ON_FACE = "create.plane-on-face"
    const val PLANE_THROUGH_POINTS = "create.plane-through-points"
    const val LINE_ALONG_EDGE = "create.line-along-edge"
    const val LINE_THROUGH_POINT = "create.line-through-point"
    const val LINE_WHERE_PLANES_MEET = "create.line-where-planes-meet"
    const val LINE_FROM_CYLINDER = "create.line-from-cylinder"
    const val LINE_FROM_CIRCLE = "create.line-from-circle"
    const val UNLINK = "element.unlink"
    const val MAKE_INDEPENDENT = "element.make-independent"
    const val RELINK = "element.relink"

    /** The command that turns the view to look from [view]'s direction. */
    fun viewCommand(view: StandardView) = "view.${view.name.lowercase()}"

    private val FILE: String get() = Language.spoken.file()
    internal val EDIT: String get() = Language.spoken.edit()
    internal val VIEW: String get() = Language.spoken.view()
    private val SELECTION: String get() = Language.spoken.selection()
    internal val CREATE: String get() = Language.spoken.create()
    private val ELEMENT: String get() = Language.spoken.element()
    private val PART: String get() = Language.spoken.part()

    private val UNWRAPPED: List<Command> get() = listOf(
        Command(UNDO, Language.spoken.undo(), EDIT, Icons.AutoMirrored.Outlined.Undo, available = {
            it.document?.undoes == true
        }) { it.document?.undo() },
        Command(REDO, Language.spoken.redo(), EDIT, Icons.AutoMirrored.Outlined.Redo, available = {
            it.document?.canRedo == true
        }) { it.document?.redo() },
        // One copy and paste for the whole app, each kind pasted in the edit context it was copied in; text being
        // typed copies and pastes as text.
        // Everything in the edit context open, as Ctrl+A picks everything in any program (report 341).
        Command(SELECT_ALL, Language.spoken.selectAll(), EDIT, Icons.Outlined.SelectAll, available = { !it.keysOwned && it.hasPart() }) {
            it.session.selectAll()
        },
        // The arrow keys step through the elements panel's rows as they are drawn (report 343).
        Command(ROW_UP, Language.spoken.selectTheRowAbove(), EDIT, Icons.Outlined.KeyboardArrowUp, available = { it.steps(-1) }) {
            it.session.stepRow(-1)
        },
        Command(ROW_DOWN, Language.spoken.selectTheRowBelow(), EDIT, Icons.Outlined.KeyboardArrowDown, available = { it.steps(1) }) {
            it.session.stepRow(1)
        },
        // What is picked, copied and pasted at once, the clipboard left as it was (report 342).
        Command(
            DUPLICATE,
            Language.spoken.duplicate(),
            EDIT,
            Icons.Outlined.FileCopy,
            forSelection = true,
            inBar = false,
            available = { !it.keysOwned && it.copyPicked()?.pastesIn(it) == true },
        ) { it.copyPicked()?.pasteIn(it) },
        Command(COPY, Language.spoken.copy(), EDIT, Icons.Outlined.ContentCopy, available = {
            !it.keysOwned && it.copyForPaste() != null
        }) {
            it.copied = it.copyForPaste()
        },
        Command(PASTE, Language.spoken.paste(), EDIT, Icons.Outlined.ContentPaste, available = {
            !it.keysOwned &&
                it.copied?.pastesIn(it) == true
        }) {
            checkNotNull(it.copied).pasteIn(it)
        },
        Command(
            DELETE,
            DELETE_TITLE,
            EDIT,
            Icons.Outlined.Delete,
            forSelection = true,
            // What is selected, whole: one thing or many, in the elements panel or on the model ([deletion]).
            available = {
                it.hasPart { session ->
                    session.sketchPicks().isNotEmpty() ||
                        (session.view.sketch.feature == null && !session.deletion().isEmpty)
                }
            },
        ) { workspace ->
            val session = workspace.session
            val sketch = session.view.sketch
            val open = sketch.feature
            if (open != null) {
                val picked = sketch.picked
                session.editSketch(open) { it.without(picked) }
                sketch.pick(null, adding = false)
            } else {
                deletePicked(workspace, session)
            }
        },
        // Faces, edges or vertices picked go and what is round them is joined: nothing of the Dissolve is kept ([dissolve]).
        Command(
            DISSOLVE,
            Language.spoken.dissolve(),
            EDIT,
            Icons.Outlined.Healing,
            forSelection = true,
            available = { it.onPart { session -> !session.dissolvable().isEmpty } },
            needs = Language.spoken.aFaceAnEdgeOrAVertex(),
        ) { it.session.dissolve() },
        Command(
            FRAME_ALL,
            Language.spoken.frameAll(),
            VIEW,
            Icons.Outlined.FitScreen,
            available = { it.hasPart() },
            looks = { workspace ->
                Look(Language.spoken.frameSelection(), Icons.Outlined.CropFree).takeIf {
                    workspace.front?.view?.selection.let {
                        it != null &&
                            it != Selection.Empty
                    }
                }
            },
        ) { it.session.view.frame() },
        Command(
            FRAME_SELECTION,
            Language.spoken.frameSelection(),
            VIEW,
            Icons.Outlined.CropFree,
            forSelection = true,
            available = { it.onPart { session -> session.view.selection != Selection.Empty } },
        ) { it.session.view.frameSelection() },
        Command(
            SHOW_ALL,
            Language.spoken.showAllVolumes(),
            VIEW,
            Icons.Outlined.Visibility,
            available = { it.hasPart { session -> session.view.hidesAny } },
        ) { it.session.view.showAll() },
        Command(
            PEEK,
            Language.spoken.lookUnderTheTool(),
            VIEW,
            Icons.Outlined.Layers,
            available = { it.front?.view?.peekable == true },
        ) { it.session.view.peeking = !it.session.view.peeking },
        Command(
            PREVIOUS,
            Language.spoken.previousSelection(),
            SELECTION,
            Icons.AutoMirrored.Outlined.ArrowBack,
            available = { it.hasPart { session -> session.view.steps.canGoBack } },
        ) { it.session.view.steps.back() },
        Command(
            NEXT,
            Language.spoken.nextSelection(),
            SELECTION,
            Icons.AutoMirrored.Outlined.ArrowForward,
            available = { it.hasPart { session -> session.view.steps.canGoForward } },
        ) { it.session.view.steps.forward() },
        Command(
            CLEAR_SELECTION,
            Language.spoken.clearSelection(),
            SELECTION,
            Icons.Outlined.Deselect,
            available = { it.onPart { session -> session.view.selection != Selection.Empty } },
        ) { it.session.view.select(Selection.Empty) },
        Command(
            BACK,
            Language.spoken.backStopDrawingFinishTheSketch(),
            SELECTION,
            Icons.AutoMirrored.Outlined.ArrowBack,
            available = {
                it.hasPart { session ->
                    session.gesturing || session.view.selection != Selection.Empty || session.view.editing != null || session.view.inPart ||
                        session.view.isolated ||
                        session.view.sketch.feature != null || session.view.reaching != null || session.view.sketch.placing ||
                        session.view.pickingFace != null || session.view.pickingForParts != null || session.view.waiting != null
                }
            },
        ) { workspace -> back(workspace.session) },
        Command(
            EDIT_ELEMENT,
            Language.spoken.edit(),
            ELEMENT,
            Icons.Outlined.Edit,
            // On the menu of anything with an edit context, opening it as a double click does (regression case 293).
            forSelection = true,
            available = { it.onPart(::editable) },
        ) { workspace -> editing(workspace.session)?.invoke() },
        Command(
            RENAME,
            Language.spoken.rename(),
            ELEMENT,
            Icons.Outlined.DriveFileRenameOutline,
            // On every named thing's own menu, in the list and on the model (regression case 278), its row shown to rename in.
            forSelection = true,
            inBar = false,
            // In an open sketch too, which is picked while it is open.
            available = { it.hasPart { session -> session.view.selection.renamable() } },
        ) { workspace ->
            workspace.panels.show(Panel.ELEMENTS)
            workspace.session.view.renaming = workspace.session.view.selection
        },
        Command(NEW_ELEMENT, Language.spoken.newElement(), ELEMENT, Icons.Outlined.Category, available = {
            it.hasPart()
        }) { it.session.newElement() },
        // Elements and volumes, under one element or several: they go into a new element where they all are.
        Command(
            GROUP,
            Language.spoken.combine(),
            ELEMENT,
            Icons.Outlined.Category,
            forSelection = true,
            available = { it.onPart { session -> session.canGroup() } },
        ) { it.session.group() },
        // An element picked dissolves, what it holds going in its place; a volume picked comes out of its element.
        Command(
            UNGROUP,
            Language.spoken.ungroup(),
            ELEMENT,
            Icons.AutoMirrored.Outlined.CallSplit,
            forSelection = true,
            available = { it.onPart { session -> session.canUngroup() } },
        ) { it.session.ungroup() },
        // A fillet, chamfer, shell or draft across elements: one in each, sharing the size they are made around (report 452).
        Command(
            SEPARATE,
            Language.spoken.separateByElement(),
            ELEMENT,
            Icons.Outlined.AccountTree,
            forSelection = true,
            inBar = false,
            available = { it.onPart { session -> session.separable() != null } },
        ) { it.session.separateByElement() },
        lockCommand(ELEMENT),
        // An add, cut or intersection acting in several elements: a linked one in each, edited as one (report 451).
        Command(CLONE_FOR_EACH, CLONE_FOR_EACH_TITLE, ELEMENT, Icons.Outlined.AccountTree, forSelection = true, inBar = false, available = {
            it.onPart { session -> session.clonable() }
        }) { it.session.cloneForEach() },
        Command(
            UNLINK,
            UNLINK_TITLE,
            ELEMENT,
            Icons.Outlined.LinkOff,
            forSelection = true,
            inBar = false,
            available = { it.hasPart { session -> session.view.sketch.feature == null && session.linkedSelection() } },
        ) { it.session.unlinkSelected() },
        // Any instance, a clone, an element, a part or an assembly, made a thing of its own.
        Command(
            MAKE_INDEPENDENT,
            MAKE_INDEPENDENT_TITLE,
            ELEMENT,
            Icons.Outlined.LinkOff,
            forSelection = true,
            inBar = false,
            available = { it.hasPart { session -> session.view.sketch.feature == null && session.instanceSelected() } },
        ) { it.session.makeIndependent() },
        Command(
            RELINK,
            RELINK_TITLE,
            ELEMENT,
            Icons.Outlined.Link,
            forSelection = true,
            available = { it.onPart { session -> session.frozenSelection() } },
        ) {
            when (val selection = it.session.view.selection) {
                is Selection.Feature -> it.session.relink(selection.id)
                is Selection.Element -> it.session.relink(selection.id)
                else -> Unit
            }
        },
        Command(
            HIDE,
            HIDE_TITLE,
            SELECTION,
            Icons.Outlined.VisibilityOff,
            forSelection = true,
            available = { it.onPart { session -> !session.selectedShown().isEmpty() } },
            looks = { workspace ->
                workspace.front?.takeIf { it.view.isHidden(it.selectedShown()) }?.let { Look(SHOW_TITLE, Icons.Outlined.Visibility) }
            },
        ) { it.session.view.toggleHidden(it.session.selectedShown()) },
        Command(
            ISOLATE,
            ISOLATE_TITLE,
            SELECTION,
            Icons.Outlined.CenterFocusStrong,
            forSelection = true,
            available = { it.onPart { session -> session.view.isolated || session.selectedShown().isolates } },
            looks = { workspace ->
                workspace.front?.takeIf { session ->
                    session.selectedShown().let { !it.isolates || session.view.isIsolated(it) } && session.view.isolated
                }?.let { Look(STOP_ISOLATING, Icons.Outlined.CenterFocusWeak) }
            },
        ) { workspace ->
            val shown = workspace.session.selectedShown()
            if (!shown.isolates) workspace.session.view.stopIsolating() else workspace.session.view.isolate(shown)
        },
        Command(
            SELECT_FEATURE,
            Language.spoken.selectTheElementThatMadeIt(),
            SELECTION,
            Icons.Outlined.AccountTree,
            forSelection = true,
            available = { it.onPart { session -> session.makersPicked().let { it.isNotEmpty() && rowsOf(it) != session.view.selection } } },
        ) { it.session.view.select(rowsOf(it.session.makersPicked())) },
    ) + convertCommand(ELEMENT) + listOf(
        Triple(FILLET, BlendShape.FILLET, Icons.Outlined.RoundedCorner),
        Triple(CHAMFER, BlendShape.CHAMFER, Glyphs.Chamfer),
    ).map { (id, shape, icon) ->
        Command(
            id,
            shape.title,
            CREATE,
            icon,
            forSelection = true,
            available = { it.onPart { session -> session.blendable().isNotEmpty() && session.onlyPicked(faces = true, edges = true) } },
            // One tool, its shape switched in its panel; each shape keeps its own key and its place in the palette.
            offeredFor = { shape == BlendShape.FILLET && onEdgesOrFaces(it) },
            offeredAs = Language.spoken.filletOrChamfer(),
            inputs = blendInputs(shape),
            makes = BlendFeature(emptyList(), BLEND_SIZE, shape),
        ) { it.session.blend(it.session.blendable(), shape) }
    } + listOf(
        // Faces picked are the openings of the volumes they lie on; a volume or body picked is hollowed closed all round.
        Command(
            SHELL,
            Language.spoken.shell(),
            CREATE,
            Glyphs.Shell,
            forSelection = true,
            available = {
                it.onPart { session ->
                    (session.pickedFaces().isNotEmpty() || session.pickedBodies().isNotEmpty()) && session.onlyPicked(faces = true)
                }
            },
            inputs = SHELL_INPUTS,
            makes = ShellFeature(SHELL_THICKNESS),
        ) { it.session.shell(it.session.pickedFaces(), it.session.pickedBodies()) },
        Command(
            DRAFT,
            Language.spoken.draft(),
            CREATE,
            Icons.Outlined.Details,
            forSelection = true,
            available = { it.onPart { session -> session.pickedFaces().isNotEmpty() && session.onlyPicked(faces = true) } },
            inputs = DRAFT_INPUTS,
            makes = DraftFeature(emptyList(), DRAFT_ANGLE),
        ) { it.session.draft(it.session.pickedFaces()) },
    ) + listOf(
        // Volumes picked are cut with a plane, a flat face or a profile, picked with them or next (docs/ux-standards.md §11).
        Command(
            CUT,
            CUT_TITLE,
            CREATE,
            Icons.Outlined.ContentCut,
            forSelection = true,
            available = { it.hasPart { session -> session.canCut() } },
            inputs = CUT_INPUTS,
        ) { it.session.openCut() },
    ) + planeCutCommands(CREATE, SELECTION) + listOf(
        Command(
            CUT_WITH_FACE,
            Language.spoken.cutWithThisFace(),
            CREATE,
            Icons.Outlined.ContentCut,
            forSelection = true,
            available = { it.onPart { session -> session.flatFacePicked() != null } },
            inputs = CUT_WITH_FACE_INPUTS,
        ) { it.session.cutWith(checkNotNull(it.session.flatFacePicked())) },
        Command(
            TURN_FACE,
            Language.spoken.rotateFace(),
            CREATE,
            Icons.Outlined.Rotate90DegreesCcw,
            forSelection = true,
            available = { it.onPart { session -> session.view.sketch.feature == null && session.turnPicked() != null } },
            inputs = TURN_FACE_INPUTS,
        ) { workspace ->
            checkNotNull(workspace.session.turnPicked()).let { (face, axis) -> workspace.session.turnFace(face, axis) }
        },
    ) + listOf(
        // The second face picked linked to the first: parallel, at the distance between them, or in its plane.
        Triple(MAKE_PARALLEL, Language.spoken.makeParallel(), FaceLinkWay.PARALLEL),
        Triple(LINK_DISTANCE, Language.spoken.linkDistance(), FaceLinkWay.DISTANCE),
        Triple(MAKE_COINCIDENT, Language.spoken.makeCoincident(), FaceLinkWay.COINCIDENT),
    ).map { (id, title, way) ->
        Command(
            id,
            title,
            CREATE,
            Icons.Outlined.Link,
            forSelection = true,
            available = {
                it.onPart { session ->
                    session.view.sketch.feature == null && session.facesToLink()?.let { (to, moved) ->
                        // Parallel faces are parallel already; a distance or one plane needs them so.
                        parallel(to, moved) != (way == FaceLinkWay.PARALLEL)
                    } == true
                }
            },
            inputs = linkInputs(way),
        ) { workspace -> checkNotNull(workspace.session.facesToLink()).let { (to, moved) -> workspace.session.linkFaces(to, moved, way) } }
    } + listOf(
        // The second face picked, one of two at least one of which is round, on the first's axis or touching it.
        Triple(MAKE_CONCENTRIC, Language.spoken.makeConcentric(), FaceLinkWay.CONCENTRIC),
        Triple(MAKE_TANGENT, Language.spoken.makeTangent(), FaceLinkWay.TANGENT),
    ).map { (id, title, way) ->
        Command(
            id,
            title,
            CREATE,
            Icons.Outlined.Link,
            forSelection = true,
            available = {
                it.onPart { session ->
                    session.view.sketch.feature == null && session.roundToLink()?.let { (to, moved) ->
                        // Concentric needs two round faces running the same way; tangent a round face and any other.
                        way != FaceLinkWay.CONCENTRIC || alongAxes(to, moved)
                    } == true
                }
            },
            inputs = linkInputs(way),
        ) { workspace -> checkNotNull(workspace.session.roundToLink()).let { (to, moved) -> workspace.session.linkFaces(to, moved, way) } }
    } + listOf(
        // Two faces of two parts picked, the document looked at whole: the parts joined as the faces suggest.
        Command(
            JOIN,
            Language.spoken.makeJoint(),
            CREATE,
            Icons.Outlined.Link,
            forSelection = true,
            available = {
                it.onPart { session ->
                    session.facesToJoin() != null || session.partsToJoin() != null || session.partToJoinTo() != null
                }
            },
            inputs = JOIN_INPUTS,
        ) { it.session.join() },
        // The same two faces kept between stops as the parts are dragged: how far one slides or turns from the other.
        Command(
            ADD_STOPS,
            Language.spoken.addStops(),
            CREATE,
            Icons.Outlined.Link,
            forSelection = true,
            available = { it.onPart { session -> session.facesToJoin() != null } },
            inputs = STOPS_INPUTS,
        ) { it.session.addStops() },
        // A part dragged stops where it runs into another, or, with this, passes through.
        Command(
            DRAG_THROUGH,
            Language.spoken.dragPartsThroughEachOther(),
            SELECTION,
            Icons.Outlined.Link,
            available = { it.onPart { session -> !session.view.inPart && session.document.parts.size > 1 } },
            looks = { workspace ->
                workspace.front?.takeIf { it.view.dragThrough }?.let { Look(Language.spoken.stopPartsWhereTheyMeet(), Icons.Outlined.Link) }
            },
        ) { it.session.view.dragThrough = !it.session.view.dragThrough },
    ) + listOf(
        // A volume, or its row with a construction line's (a pattern) or plane's (a mirror) picked with it.
        Command(
            PATTERN,
            Language.spoken.pattern(),
            CREATE,
            Icons.Outlined.ViewWeek,
            forSelection = true,
            inputs = PATTERN_INPUTS,
            makes = PATTERN_START,
            available = { it.onPart { session -> session.repeatPicks(DatumGeometry.Line::class) != null } },
        ) { workspace ->
            checkNotNull(workspace.session.repeatPicks(DatumGeometry.Line::class)).let { (repeated, along) ->
                workspace.session.pattern(repeated, along)
            }
        },
        Command(
            MIRROR,
            Language.spoken.mirror(),
            CREATE,
            Icons.Outlined.Flip,
            forSelection = true,
            inputs = MIRROR_INPUTS,
            makes = MIRROR_START,
            available = { it.onPart { session -> session.repeatPicks(DatumGeometry.Plane::class) != null } },
        ) { workspace ->
            checkNotNull(workspace.session.repeatPicks(DatumGeometry.Plane::class)).let { (repeated, plane) ->
                workspace.session.mirror(repeated, plane)
            }
        },
    ) + slicerCommands(FILE) + copyAsInstanceCommand(CREATE) + pasteAsCopyCommand(EDIT) + suppressCommands(EDIT) +
        partMaterialCommand(CREATE) +
        patternPartsCommand(CREATE) +
        mirrorPartsCommand(CREATE) +
        Primitive.entries.map(::primitiveCommand) +
        Command(ADD_SPHERE, Language.spoken.addSphere(), CREATE, Icons.Outlined.Language, available = {
            it.hasPart()
        }, inputs = SPHERE_INPUTS) {
            it.session.add("sphere", sphere(RADIUS))
        } + Command(ADD_CODE, Language.spoken.addCodeElement(), CREATE, Icons.Outlined.Code, available = { it.hasPart() }) {
            // A volume written as code, its size a parameter, open to edit: the code beside the model.
            it.session.add("code", CodeFeature(CODE_START))
        } + listOf(
            // The elements panel's rows folded and opened by key, as a code editor folds.
            Command(FOLD, Language.spoken.fold(), ELEMENT, Icons.Outlined.UnfoldLess, available = {
                it.onPart { session -> session.foldRows(open = false, picked = true, apply = false) }
            }) {
                it.session.foldRows(open = false, picked = true)
            },
            Command(UNFOLD, Language.spoken.unfold(), ELEMENT, Icons.Outlined.UnfoldMore, available = {
                it.onPart { session -> session.foldRows(open = true, picked = true, apply = false) }
            }) {
                it.session.foldRows(open = true, picked = true)
            },
            Command(FOLD_ALL, Language.spoken.foldAll(), ELEMENT, Icons.Outlined.UnfoldLess, available = {
                it.hasPart()
            }) { it.session.foldRows(open = false, picked = false) },
            Command(UNFOLD_ALL, Language.spoken.unfoldAll(), ELEMENT, Icons.Outlined.UnfoldMore, available = {
                it.hasPart()
            }) { it.session.foldRows(open = true, picked = false) },
        ) + listOf(
            // A tap runs the one way the selection allows, or else opens its menu, every way of which opens as an operation.
            Command(ADD_PLANE, Language.spoken.addConstructionPlane(), CREATE, iconOf(Datum.Plane()), available = { it.hasPart() }) {
                it.tapTool(HoldTools.PLANE)
            },
            Command(ADD_LINE, Language.spoken.addConstructionLine(), CREATE, iconOf(Datum.Line()), available = { it.hasPart() }) {
                it.tapTool(HoldTools.LINE)
            },
            Command(ADD_POINT, Language.spoken.addConstructionPoint(), CREATE, iconOf(Datum.Point()), available = { it.hasPart() }) {
                it.tapTool(HoldTools.POINT)
            },
        ) + HoldTools.COMMANDS + StandardView.entries.map { view ->
            Command(viewCommand(view), "${view.title} view", VIEW, Icons.Outlined._3dRotation, available = { it.hasPart() }) {
                it.session.view.turnToWorlds(view.direction)
            }
        } + SelectionGroups.COMMANDS + QuickLists.COMMANDS +
        ElementsSearchCommands.ALL + SketchCommands.ALL + DrawingCommands.ALL +
        RowCommands.ALL +
        MoveCommands.ALL + ImageCommands.ALL +
        RoleCommands.ALL +
        ReportCommands.ALL + TabCommands.ALL + ViewCommands.ALL + ProjectCommands.ALL + GitHubCommands.ALL

    /** What every selection can do, in the order a clicky action bar holds it, [DELETE] last. */
    val FOR_ANY_SELECTION = listOf(HIDE, ISOLATE, FRAME_SELECTION, DUPLICATE, DELETE)

    /** Every command, each tool that works on picks able to open and wait for them (regression case 641). */
    val STANDARD: List<Command>
        get() {
            // Read in a composable, the language it was made in is a dependency of it: a new language makes the list again.
            val said = Language.spoken
            return made?.takeIf { it.first === said }?.second
                ?: (DocumentCommands.ALL + UNWRAPPED).map(WaitingTools::waiting).also { made = said to it }
        }

    private var made: Pair<Strings, List<Command>>? = null

    /**
     * The hamburger menu's groups, in order, a divider between each: the app's and the document's commands alone; tools
     * that model are on the toolbar, in their hold menus, beside the selection and in the palette (report 657).
     */
    val MENU: List<List<String>> = listOf(
        // Files alone: Undo and Redo are on the title bar, a tab is opened by its +, parts and drawings are added where
        // the model is. New, Open, Save, Save as, Close, Preferences and the feedback card are the host's
        // menu's own, and Open from GitHub… goes under its Open ([dittoMenu]).
        listOf(ProjectCommands.SAVE_AS_PROJECT, GitHubCommands.CONNECT, GitHubCommands.DISCONNECT, EXPORT, SEND_TO_SLICER),
        listOf(IMPORT_DOCUMENT, REFRESH_IMPORTS, SketchCommands.IMPORT_DXF, IMPORT_IMAGE),
    )
}

/** Whether a document is in front and [test] holds for it. */
internal fun Workspace.hasPart(test: (Session) -> Boolean = { true }) = front?.let(test) == true

/** Whether the arrow keys have a row [by] rows from the last picked to step to, while nothing is typed. */
private fun Workspace.steps(by: Int) = !typing && hasPart { it.rowStep(by) != null }

/** Whether a document is in front with no sketch open in it, and [test] holds for it: its own selection actions. */
internal fun Workspace.onPart(test: (Session) -> Boolean) = hasPart { session -> session.view.sketch.feature == null && test(session) }

/** The document in front, which a command for one is only available with. */
internal val Workspace.session: Session get() = checkNotNull(front) { Language.spoken.noDocumentIsInFront() }

/** The features that made each thing picked, once each, as rows of the elements panel. */
private fun Session.makersPicked(): List<Selection> = view.selection.items.mapNotNull(::featureOf).distinct().map(Selection::Feature)

/** The feature whose volume is picked, as a body or as the feature itself, where it made or acted with one. */
private fun Session.pickedVolume(): Repeated? = repeatedOf(view.selection)

// What [picked] repeats: a body whole, as every other feature leaves it, an element's one solid, as a composite whose
// pieces are joined is one, or a feature's volume; null for anything else.
private fun Session.repeatedOf(picked: Selection): Repeated? = when (picked) {
    is Selection.Body -> Repeated(picked.id.creator, picked.id)
    is Selection.Element -> evaluation.elementBodies[picked.id]?.keys?.singleOrNull()?.let { Repeated(it.creator, it) }
    is Selection.Feature -> Repeated(picked.id).takeIf { part.featureOrNull(picked.id)?.definition !is ConstructionFeature }
    else -> null
}?.takeIf { volumesOf(it).isNotEmpty() }

/** Deletes what is picked, saying so where the document's last part is kept. */
private fun deletePicked(workspace: Workspace, session: Session) {
    val deletion = session.deletion()
    session.delete(deletion)
    if (deletion.keptLastPart) {
        workspace.notices.notify(Tab.Part(session), Notice(Language.spoken.cannotDeleteLastPart(), failed = false))
    }
}

/**
 * The volume picked to repeat, and what is picked beside it that gives its plane or line, as a click on it would once the
 * command is made: a construction plane or line, its row beside the volume's, or one face or edge clicked with Ctrl beside
 * it; a flat face for a mirror, a round or flat face or a straight edge for a pattern. Null where that is not what is picked.
 */
internal fun Session.repeatPicks(kind: KClass<out DatumGeometry>): Pair<Repeated, Pick?>? {
    val rows = (view.selection as? Selection.Rows)?.rows ?: return pickedVolume()?.let { it to null }
    if (rows.size != 2) return null
    val datum = rows.filterIsInstance<Selection.Feature>().singleOrNull { kind.isInstance(evaluation.datums[it.id]) }
    val given = datum?.let { Pick.OnDatum(it.id) } ?: rows[1].picks.takeIf { it.datums.isEmpty() }?.each()?.singleOrNull()
        ?.takeIf { givesFor(kind, it) } ?: return null
    val volume = rows.singleOrNull { it != (datum ?: rows[1]) }?.let(::repeatedOf) ?: return null
    return volume to given
}

// Whether [pick], a face or an edge on the model, can give a repeat that asks for construction geometry of [kind] its
// plane or line: a flat face of a volume a plane; a round or flat face, or a straight edge between two faces, a line.
internal fun Session.givesFor(kind: KClass<out DatumGeometry>, pick: Pick): Boolean {
    val line = kind == DatumGeometry.Line::class
    return when (pick) {
        is Pick.OnFace -> toolOf(pick.key.body) == null &&
            (pick.key.isOn(Plane::class) || (line && (pick.key.isOn(Cylinder::class) || pick.key.isOn(Cone::class))))
        is Pick.OnEdge -> line && toolOf(pick.key.body) == null && pick.key.isAlong(Line::class) && pick.key.faces.size == 2
        else -> false
    }
}

/** The picked faces a feature can name: none of a tool volume's. */
private fun Session.pickedFaces() = view.selection.picks.faces.filter { toolOf(it.body) == null }

/**
 * Whether a blend is offered beside what is picked: on edges and faces, not on whole volumes, where rounding every edge
 * is reached from the palette and its key. A shell is offered on a volume or an element whole,
 * which it hollows (regression case 645).
 */
private fun onEdgesOrFaces(workspace: Workspace): Boolean = workspace.front?.pickedBodies()?.isEmpty() == true

/** The bodies a picked volume, body or element is, an element's combined: what a shell closed all round hollows. */
private fun Session.pickedBodies(): List<BodyId> = when (val selection = view.selection) {
    is Selection.Body -> listOf(selection.id)
    is Selection.Feature -> evaluation.featureBodies[selection.id]?.keys?.toList().orEmpty()
    is Selection.Element -> evaluation.elementBodies[selection.id]?.keys?.toList().orEmpty()
    else -> emptyList()
}

/**
 * What a blend can take of what is picked: the edges that lie between two faces, faces, every edge round each, and
 * volumes, every edge of each; none of a tool volume's.
 */
private fun Session.blendable() = Blended(
    view.selection.picks.edges.filter { it.faces.size == 2 && toolOf(it.body) == null },
    pickedFaces(),
    pickedBodies(),
)

// What has a name to rename in place: an assembly, a part, an element or a volume.
private fun Selection.renamable() =
    this is Selection.Element || this is Selection.Feature || this is Selection.Part || this is Selection.Assembly

// What Delete takes out of the open sketch: its picked points, curves and constraints. A region is what its curves
// close, with nothing of its own to take out.
private fun Session.sketchPicks() =
    if (view.sketch.feature == null) emptyList() else view.sketch.picked.filterNot { it is SketchItem.Region }

/** One step back: a curve half drawn, what is picked in the sketch, its tool, the sketch, the selection, the element open, the part. */
private fun back(session: Session) {
    val view = session.view
    val sketch = view.sketch
    val editing = view.editing
    when {
        // A drag under way is taken back first, as if it had never begun, as undo takes it back (report 578).
        session.gesturing && session.openTool() == null -> session.undo()
        view.reaching != null -> view.reaching = null
        // A tool waiting for its picks closes as Cancel closes it, and nothing else with it.
        view.waiting != null -> session.cancelWaiting()
        view.pickingFace != null -> view.pickingFace = null
        view.pickingForParts != null -> view.pickingPattern = null
        view.pickingCurves != null -> session.stopPickingCurves()
        sketch.placing -> sketch.place(false)
        sketch.offsetting != null -> session.cancelOffset()
        sketch.patterning != null -> sketch.patterning = null
        sketch.sizing != null -> sketch.sizing = null
        sketch.feature != null && sketch.placed.isNotEmpty() -> sketch.placed = emptyList()
        sketch.feature != null && sketch.chainedFrom != null -> {
            sketch.chainedFrom = null
            sketch.spaceLock = null
            sketch.spaceAim = null
        }
        // A constraint waiting for its picks stops waiting, and lets go of those it had.
        sketch.feature != null && sketch.arming != null -> {
            sketch.arm(null)
            sketch.pick(null, adding = false)
        }
        sketch.feature != null && sketch.picked.isNotEmpty() -> sketch.pick(null, adding = false)
        sketch.feature != null && sketch.tool != SketchTool.SELECT -> sketch.use(SketchTool.SELECT)
        sketch.feature != null -> sketch.open(null)
        // What is open is selected as it opens: that selection alone, Escape goes out of it.
        view.selection != Selection.Empty && view.selection != view.opened() -> view.select(Selection.Empty)
        view.isolated -> view.stopIsolating()
        view.operation != null -> session.cancelOperation()
        editing != null -> view.enter(session.part.element(editing).parent)
        view.inPart -> view.enterPart(null)
        view.assembly != null -> view.leaveAssembly()
    }
}

private fun Session.selectedShown() = view.shownBy(view.selection)

// What a primitive added from a command is drawn at; each size is an expression the user edits from there.
private const val SIZE = "20 mm"
private const val RADIUS = "10 mm"

/** What a fillet or a chamfer acts on. */
private fun blendInputs(shape: BlendShape) = listOf(
    ToolInput.Picks(
        setOf(PickKind.EDGE, PickKind.FACE, PickKind.VOLUME),
        "Pick edges, faces or volumes to ${if (shape == BlendShape.FILLET) "round" else "chamfer"}",
    ),
)

/** What linking two faces [way] takes. */
private fun linkInputs(way: FaceLinkWay) = listOf(
    ToolInput.Picks(
        setOf(PickKind.FACE),
        when (way) {
            FaceLinkWay.PARALLEL -> Language.spoken.pickTwoFlatFaces()
            FaceLinkWay.CONCENTRIC -> Language.spoken.pickTwoRoundFaces()
            FaceLinkWay.TANGENT -> Language.spoken.pickARoundFaceAndAnother()
            FaceLinkWay.DISTANCE, FaceLinkWay.COINCIDENT -> Language.spoken.pickTwoParallelFaces()
        },
    ),
)

private val SHELL_INPUTS get() = listOf(ToolInput.Picks(setOf(PickKind.FACE, PickKind.VOLUME), Language.spoken.pickTheFacesToOpenOr()))
private val DRAFT_INPUTS get() = listOf(ToolInput.Picks(setOf(PickKind.FACE), Language.spoken.pickTheFacesToDraft()))
private val CUT_INPUTS get() =
    listOf(ToolInput.Picks(setOf(PickKind.VOLUME, PickKind.FEATURE, PickKind.ELEMENT), Language.spoken.pickTheVolumesToCut()))
private val CUT_WITH_FACE_INPUTS get() = listOf(ToolInput.Picks(setOf(PickKind.FACE), Language.spoken.pickAFlatFaceToCut()))
private val TURN_FACE_INPUTS get() = listOf(
    ToolInput.Picks(setOf(PickKind.FACE, PickKind.EDGE, PickKind.FEATURE), Language.spoken.pickAFlatFaceAndAn()),
)

/** What a joint and its stops are made between. */
private val ON_TWO_PARTS: String get() = Language.spoken.pickAFaceOnEachOf()
private val JOIN_INPUTS = listOf(ToolInput.Picks(setOf(PickKind.FACE, PickKind.PART), ON_TWO_PARTS))
private val STOPS_INPUTS = listOf(ToolInput.Picks(setOf(PickKind.FACE, PickKind.PART), ON_TWO_PARTS))

/** What a pattern or a mirror repeats, and what along or in. */
private val REPEATED = setOf(PickKind.VOLUME, PickKind.FEATURE, PickKind.ELEMENT)
private val PATTERN_INPUTS get() = listOf(ToolInput.Picks(REPEATED, Language.spoken.pickAVolumeAndAConstruction()))
private val MIRROR_INPUTS get() = listOf(ToolInput.Picks(REPEATED, Language.spoken.pickAVolumeAndAConstruction2()))

/** The volume a pattern's or a mirror's tool is given, as its starting values are told before one is. */
private val PICKED_VOLUME = FeatureId("picked")
private val PATTERN_START = PatternFeature(PICKED_VOLUME, Placement.Along(), PATTERN_COUNT)
private val MIRROR_START = MirrorFeature(PICKED_VOLUME)
private val SPHERE_INPUTS = listOf(ToolInput.Size(SizeField.RADIUS, RADIUS))

/** What a code element added starts as: a box sized by a parameter, to change and build on. */
private const val CODE_START = "val size by param(20.mm)\nval box by volume(box(size, size, size))\n"

/** [primitive]'s command: on a flat face or a point picked it stands there, linked to it; with nothing picked, at the origin. */
private fun primitiveCommand(primitive: Primitive) = Command(
    primitive.id,
    primitive.title,
    Commands.CREATE,
    primitive.icon,
    forSelection = true,
    available = { it.hasPart() },
    offeredFor = { it.onPart { session -> session.primitivePicks() != null } },
    makes = primitive.makes,
) {
    it.session.add(primitive.base, primitive.makes, tied = it.session.primitivePlace(primitive.makes))
}

/** The bodies and volumes a command adds at the origin, each a profile swept along Z. */
private enum class Primitive(
    val id: String,
    private val titleSaid: () -> String,
    val icon: ImageVector,
    private val baseSaid: () -> String,
    val profile: ProfileDefinition,
    val operation: Operation,
) {
    BOX(
        Commands.ADD_BOX,
        { Language.spoken.addBox() },
        Icons.Outlined.CropSquare,
        { "box" },
        ProfileDefinition.Rectangle(SIZE, SIZE),
        Operation.NewBody,
    ),
    CYLINDER(
        Commands.ADD_CYLINDER,
        { Language.spoken.addCylinder() },
        Icons.Outlined.RadioButtonUnchecked,
        { "cylinder" },
        ProfileDefinition.Circle(RADIUS),
        Operation.NewBody,
    ),
    PRISM(
        Commands.ADD_PRISM,
        { Language.spoken.addPrism() },
        Icons.Outlined.Hexagon,
        { "prism" },
        ProfileDefinition.Polygon(RADIUS, FIRST_SIDES.toString()),
        Operation.NewBody,
    ),
    BOX_CUT(
        Commands.CUT_BOX,
        { Language.spoken.cutWithABox() },
        Icons.Outlined.ContentCut,
        { Language.spoken.boxCut() },
        ProfileDefinition.Rectangle(SIZE, SIZE),
        Operation.Cut(),
    ),
    BOSS(
        Commands.ADD_TO_BOX,
        { Language.spoken.addABoxOntoIt() },
        Icons.Outlined.AddBox,
        { "boss" },
        ProfileDefinition.Rectangle(SIZE, SIZE),
        Operation.Add(),
    ),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()

    /** The words, in the language spoken now. */
    val base: String get() = baseSaid()

    /** What it adds, as it starts. */
    val makes: ExtrudeFeature get() = ExtrudeFeature(profile, SIZE, operation = operation)
}

/** The views a command turns to, each by the direction it looks from in the world's axes. */
enum class StandardView(private val titleSaid: () -> String, val direction: Vec3) {
    FRONT({ Language.spoken.front() }, Vec3(0.0, -1.0, 0.0)),
    BACK({ Language.spoken.back() }, Vec3(0.0, 1.0, 0.0)),
    RIGHT({ Language.spoken.right() }, Vec3(1.0, 0.0, 0.0)),
    LEFT({ Language.spoken.left() }, Vec3(-1.0, 0.0, 0.0)),
    TOP({ Language.spoken.top() }, Vec3(0.0, 0.0, 1.0)),
    BOTTOM({ Language.spoken.bottom() }, Vec3(0.0, 0.0, -1.0)),
    ISOMETRIC({ Language.spoken.isometric() }, Vec3(1.0, -1.0, 1.0)),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()
}
