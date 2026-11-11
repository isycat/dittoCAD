package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.ChangeHistory
import androidx.compose.material.icons.outlined.Close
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
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tab
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined._3dRotation
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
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
    const val NEW_DOCUMENT = "document.new"
    const val ADD_PART = "part.add"
    const val CLOSE_TAB = "document.close"
    const val OPEN = "document.open"
    const val SAVE = "document.save"
    const val SAVE_AS = "document.save-as"
    const val SAVE_AS_STEP = "document.save-as-step"
    const val SAVE_AS_STEPX = "document.save-as-stepx"
    const val SETTINGS = "app.settings"
    const val UNDO = "edit.undo"
    const val REDO = "edit.redo"
    const val DELETE = "edit.delete"
    const val COPY = "edit.copy"
    const val PASTE = "edit.paste"
    const val SUPPRESS_FEATURE = "feature.suppress"
    const val PALETTE = "view.command-palette"
    const val FRAME_ALL = "view.frame-all"
    const val FRAME_SELECTION = "view.frame-selection"
    const val SHOW_ALL = "view.show-all"
    const val CLEAR_SELECTION = "selection.clear"
    const val BACK = "selection.back"
    const val PREVIOUS = "selection.previous"
    const val NEXT = "selection.next"
    const val EDIT_ELEMENT = "element.edit"
    const val NEW_ELEMENT = "element.new"
    const val DISSOLVE = "element.dissolve"
    const val RENAME = "selection.rename"
    const val MAKE_ELEMENT = "element.make"
    const val HIDE = "selection.hide"
    const val ISOLATE = "selection.isolate"
    const val SELECT_FEATURE = "selection.feature"
    const val FILLET = "feature.fillet"
    const val CHAMFER = "feature.chamfer"
    const val SHELL = "feature.shell"
    const val DRAFT = "feature.draft"
    const val PATTERN = "feature.pattern"
    const val CUTTING_PLANE = "feature.cutting-plane"
    const val PLAIN_PLANE = "feature.plain-plane"
    const val KEEP_TOGETHER = "pieces.keep-together"
    const val CUT_WITH_FACE = "feature.cut-with-face"
    const val MIRROR = "feature.mirror"
    const val ADD_BOX = "create.box"
    const val ADD_CYLINDER = "create.cylinder"
    const val CUT_BOX = "create.cut-box"
    const val ADD_TO_BOX = "create.add-box"
    const val ADD_PLANE = "create.plane"
    const val ADD_LINE = "create.line"
    const val ADD_RAY = "create.ray"
    const val ADD_POINT = "create.point"
    const val POINT_AT_CORNER = "create.point-at-corner"
    const val PLANE_ON_FACE = "create.plane-on-face"
    const val PLANE_THROUGH_POINTS = "create.plane-through-points"
    const val LINE_ALONG_EDGE = "create.line-along-edge"
    const val LINE_THROUGH_POINT = "create.line-through-point"
    const val UNLINK = "element.unlink"
    const val RELINK = "element.relink"

    /** The command that turns the view to look from [view]'s direction. */
    fun viewCommand(view: StandardView) = "view.${view.name.lowercase()}"

    private const val FILE = "File"
    private const val EDIT = "Edit"
    private const val VIEW = "View"
    private const val SELECTION = "Selection"
    private const val CREATE = "Create"
    private const val ELEMENT = "Element"
    private const val PART = "Part"

    /** Whether a document is in front and [test] holds for it. */
    private fun Workspace.hasPart(test: (Session) -> Boolean = { true }) = front?.let(test) == true

    /** Whether a document is in front with no sketch open in it, and [test] holds for it: its own selection actions. */
    private fun Workspace.onPart(test: (Session) -> Boolean) = hasPart { session -> session.view.sketch.feature == null && test(session) }

    /** The document in front, which a command for one is only available with. */
    private val Workspace.session: Session get() = checkNotNull(front) { "no document is in front" }

    private fun Session.selectedFeature() = (view.selection as? Selection.Feature)?.id

    /** The feature whose volume is picked, as a body or as the feature itself, where it made or acted with one. */
    private fun Session.pickedVolume(): Repeated? = when (val selection = view.selection) {
        // A body picked is repeated whole, as every other feature leaves it.
        is Selection.Body -> Repeated(selection.id.creator, selection.id)
        is Selection.Feature -> Repeated(selection.id)
        else -> null
    }?.takeIf { volumesOf(it).isNotEmpty() }

    /** The picked faces a feature can name: none of a tool volume's. */
    private fun Session.pickedFaces() = view.selection.picks.faces.filter { toolOf(it.body) == null }

    /** The bodies a picked volume or body is: what a shell closed all round hollows. */
    private fun Session.pickedBodies(): List<BodyId> = when (val selection = view.selection) {
        is Selection.Body -> listOf(selection.id)
        is Selection.Feature -> evaluation.featureBodies[selection.id]?.keys?.toList().orEmpty()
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

    private fun Session.selectedElement() = (view.selection as? Selection.Element)?.id

    // What has a name to rename in place: a part, an element or a volume.
    private fun Selection.renamable() = this is Selection.Element || this is Selection.Feature || this is Selection.Part

    /** The part selected, where it can be opened: any but the one being edited. */
    private fun Session.selectedPart() = (view.selection as? Selection.Part)?.id?.takeIf { !view.inPart || it != active }

    /** The part selected, where the document has another: a document keeps at least one. */
    private fun Session.removablePart() = (view.selection as? Selection.Part)?.id?.takeIf { document.parts.size > 1 }

    /**
     * A command offered for the selection that adds the construction plane or line [datum] places from it, named after
     * [base], and selects it; offered only where the selection places one.
     */
    private fun placing(id: String, title: String, icon: ImageVector, base: String, datum: (Session) -> Datum?) = Command(
        id,
        title,
        CREATE,
        icon,
        forSelection = true,
        available = { it.onPart { part -> part.view.sketch.feature == null && datum(part) != null } },
    ) { it.session.add(base, FeatureDefinition.Construction(checkNotNull(datum(it.session)))) }

    /**
     * Whether what is selected holds a link that can be cut now: a feature that follows a sketch, a face or a plane that
     * is there, or an element with one inside.
     */
    private fun Session.linkedSelection(): Boolean = when (val selection = view.selection) {
        is Selection.Feature -> canUnlink(selection.id)
        is Selection.Element -> canUnlink(selection.id)
        else -> false
    }

    /** Whether what is selected holds a cut link it can follow again: a feature, or an element with one inside. */
    private fun Session.frozenSelection(): Boolean = when (val selection = view.selection) {
        is Selection.Feature -> isFrozen(selection.id)
        is Selection.Element -> canRelink(selection.id)
        else -> false
    }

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
            view.reaching != null -> view.reaching = null
            view.pickingFace != null -> view.pickingFace = null
            view.pickingCurves != null -> view.pickingCurves = null
            sketch.placing -> sketch.place(false)
            sketch.feature != null && sketch.placed.isNotEmpty() -> sketch.placed = emptyList()
            sketch.feature != null && sketch.picked.isNotEmpty() -> sketch.pick(null, adding = false)
            sketch.feature != null && sketch.tool != SketchTool.SELECT -> sketch.use(SketchTool.SELECT)
            sketch.feature != null -> sketch.open(null)
            view.selection != Selection.Empty -> view.select(Selection.Empty)
            view.operation != null -> view.enter(editing)
            editing != null -> view.enter(session.part.element(editing).parent)
            view.inPart -> view.enterPart(null)
        }
    }

    private fun Session.selectedShown() = view.shownBy(view.selection)

    val STANDARD: List<Command> = listOf(
        Command(NEW_TAB, "New tab", FILE, Icons.Outlined.Tab) { it.openStart() },
        Command(NEW_DOCUMENT, "New document", FILE, Icons.Outlined.Add) { it.newDocument() },
        Command(ADD_PART, "Add part", PART, Icons.Outlined.ViewInAr, available = { it.hasPart() }) { it.session.addPart() },
        Command(CLOSE_TAB, "Close tab", FILE, Icons.Outlined.Close) { it.requestClose(it.shown) },
        Command(OPEN, "Open…", FILE, Icons.Outlined.FolderOpen, available = { it.files != null }) {
            checkNotNull(it.files).request(FileRequest.Open)
        },
        Command(SAVE, "Save", FILE, Icons.Outlined.Save, available = { it.files != null && it.hasPart() }) {
            checkNotNull(it.files).request(FileRequest.Save(it.session, ask = false))
        },
        Command(SAVE_AS, "Save as…", FILE, Icons.Outlined.SaveAs, available = { it.files != null && it.hasPart() }) {
            checkNotNull(it.files).request(FileRequest.Save(it.session, ask = true))
        },
        Command(SAVE_AS_STEP, "Save as STEP…", FILE, Icons.Outlined.SaveAs, available = { it.files != null && it.hasPart() }) {
            checkNotNull(it.files).request(FileRequest.Save(it.session, ask = true, form = FileForm.STEP))
        },
        Command(SAVE_AS_STEPX, "Save as STEPX…", FILE, Icons.Outlined.SaveAs, available = { it.files != null && it.hasPart() }) {
            checkNotNull(it.files).request(FileRequest.Save(it.session, ask = true, form = FileForm.STEPX))
        },
        Command(SETTINGS, "Settings", FILE, Icons.Outlined.Settings) { it.openSettings() },
        Command(UNDO, "Undo", EDIT, Icons.AutoMirrored.Outlined.Undo, available = { it.hasPart(Session::canUndo) }) { it.session.undo() },
        Command(REDO, "Redo", EDIT, Icons.AutoMirrored.Outlined.Redo, available = { it.hasPart(Session::canRedo) }) { it.session.redo() },
        // One copy and paste for the whole app, each kind pasted in the edit context it was copied in; text being
        // typed copies and pastes as text.
        Command(COPY, "Copy", EDIT, Icons.Outlined.ContentCopy, available = { !it.typing && it.copyPicked() != null }) {
            it.copied = it.copyPicked()
        },
        Command(PASTE, "Paste", EDIT, Icons.Outlined.ContentPaste, available = { !it.typing && it.copied?.pastesIn(it) == true }) {
            checkNotNull(it.copied).pasteIn(it)
        },
        Command(
            DELETE,
            "Delete",
            EDIT,
            Icons.Outlined.Delete,
            forSelection = true,
            available = {
                it.hasPart { session ->
                    session.sketchPicks().isNotEmpty() ||
                        (session.view.sketch.feature == null && (session.selectedFeature() != null || session.selectedElement() != null)) ||
                        session.removablePart() != null
                }
            },
        ) { workspace ->
            val session = workspace.session
            val sketch = session.view.sketch
            val open = sketch.feature
            when {
                open != null -> {
                    val picked = sketch.picked
                    session.editSketch(open) { it.without(picked) }
                    sketch.pick(null, adding = false)
                }
                session.removablePart() != null -> session.removePart(checkNotNull(session.removablePart()))
                else -> session.selectedElement()?.let(session::deleteElement) ?: session.delete(checkNotNull(session.selectedFeature()))
            }
        },
        Command(
            SUPPRESS_FEATURE,
            "Suppress or apply feature",
            EDIT,
            Icons.Outlined.Block,
            forSelection = true,
            available = { it.onPart { session -> session.selectedFeature() != null } },
        ) { it.session.update(checkNotNull(it.session.selectedFeature())) { feature -> feature.copy(suppressed = !feature.suppressed) } },
        Command(FRAME_ALL, "Frame all", VIEW, Icons.Outlined.FitScreen, available = { it.hasPart() }) { it.session.view.frameAll() },
        Command(
            FRAME_SELECTION,
            "Frame selection",
            VIEW,
            Icons.Outlined.CropFree,
            forSelection = true,
            available = { it.onPart { session -> session.view.selection != Selection.Empty } },
        ) { it.session.view.frameSelection() },
        Command(
            SHOW_ALL,
            "Show all volumes",
            VIEW,
            Icons.Outlined.Visibility,
            available = { it.hasPart { session -> session.view.hidesAny } },
        ) { it.session.view.showAll() },
        Command(PALETTE, "Command palette", VIEW, Icons.Outlined.Search) { it.paletteOpen = !it.paletteOpen },
        Command(
            PREVIOUS,
            "Previous selection",
            SELECTION,
            Icons.AutoMirrored.Outlined.ArrowBack,
            available = { it.hasPart { session -> session.view.steps.canGoBack } },
        ) { it.session.view.steps.back() },
        Command(
            NEXT,
            "Next selection",
            SELECTION,
            Icons.AutoMirrored.Outlined.ArrowForward,
            available = { it.hasPart { session -> session.view.steps.canGoForward } },
        ) { it.session.view.steps.forward() },
        Command(
            CLEAR_SELECTION,
            "Clear selection",
            SELECTION,
            Icons.Outlined.Deselect,
            available = { it.onPart { session -> session.view.selection != Selection.Empty } },
        ) { it.session.view.select(Selection.Empty) },
        Command(
            BACK,
            "Back: stop drawing, clear the selection, finish the sketch, then leave the operation, the element, then the part",
            SELECTION,
            Icons.AutoMirrored.Outlined.ArrowBack,
            available = {
                it.hasPart { session ->
                    session.view.selection != Selection.Empty || session.view.editing != null || session.view.inPart ||
                        session.view.sketch.feature != null || session.view.reaching != null || session.view.sketch.placing ||
                        session.view.pickingFace != null
                }
            },
        ) { workspace -> back(workspace.session) },
        Command(
            EDIT_ELEMENT,
            "Edit in place",
            ELEMENT,
            Icons.Outlined.Edit,
            forSelection = true,
            available = { it.onPart { session -> session.selectedElement() != null || session.selectedPart() != null } },
        ) { workspace ->
            val session = workspace.session
            session.selectedPart()?.let(session.view::enterPart) ?: session.view.enter(session.selectedElement())
        },
        Command(
            RENAME,
            "Rename",
            ELEMENT,
            Icons.Outlined.DriveFileRenameOutline,
            available = { it.onPart { session -> session.view.selection.renamable() } },
        ) { it.session.view.renaming = it.session.view.selection },
        Command(NEW_ELEMENT, "New element", ELEMENT, Icons.Outlined.Category, available = { it.hasPart() }) { it.session.newElement() },
        // Any element, composed of volumes or of other elements: what it holds goes in its place.
        Command(
            DISSOLVE,
            "Dissolve element",
            ELEMENT,
            Icons.AutoMirrored.Outlined.CallSplit,
            forSelection = true,
            available = { it.onPart { session -> session.selectedElement() != null } },
        ) { it.session.dissolve(checkNotNull(it.session.selectedElement())) },
        Command(
            UNLINK,
            "Unlink",
            ELEMENT,
            Icons.Outlined.LinkOff,
            forSelection = true,
            available = { it.onPart { session -> session.linkedSelection() } },
        ) {
            when (val selection = it.session.view.selection) {
                is Selection.Feature -> it.session.unlink(selection.id)
                is Selection.Element -> it.session.unlink(selection.id)
                else -> Unit
            }
        },
        Command(
            RELINK,
            "Link again",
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
            MAKE_ELEMENT,
            "Make an element of it",
            ELEMENT,
            Icons.Outlined.Category,
            forSelection = true,
            available = { it.onPart { session -> session.selectedFeature() != null && session.view.selection is Selection.Feature } },
        ) { it.session.makeElementOf(checkNotNull(it.session.selectedFeature())) },
        Command(
            HIDE,
            "Hide or show",
            SELECTION,
            Icons.Outlined.VisibilityOff,
            forSelection = true,
            available = { it.onPart { session -> !session.selectedShown().isEmpty() } },
        ) { it.session.view.toggleHidden(it.session.selectedShown()) },
        Command(
            ISOLATE,
            "Isolate",
            SELECTION,
            Icons.Outlined.CenterFocusStrong,
            forSelection = true,
            available = { it.onPart { session -> !session.selectedShown().isEmpty() } },
        ) { it.session.view.isolate(it.session.selectedShown()) },
        Command(
            SELECT_FEATURE,
            "Select the feature that made it",
            SELECTION,
            Icons.Outlined.AccountTree,
            forSelection = true,
            available = {
                it.onPart { session -> session.view.selection !is Selection.Feature && featureOf(session.view.selection) != null }
            },
        ) { it.session.view.select(Selection.Feature(checkNotNull(featureOf(it.session.view.selection)))) },
    ) + listOf(
        Triple(FILLET, BlendShape.FILLET, Icons.Outlined.RoundedCorner),
        Triple(CHAMFER, BlendShape.CHAMFER, Icons.Outlined.ChangeHistory),
    ).map { (id, shape, icon) ->
        Command(
            id,
            shape.word.replaceFirstChar(Char::uppercase),
            CREATE,
            icon,
            forSelection = true,
            available = { it.onPart { session -> session.blendable().isNotEmpty() } },
        ) { it.session.blend(it.session.blendable(), shape) }
    } + listOf(
        // Faces picked are the openings of the volumes they lie on; a volume or body picked is hollowed closed all round.
        Command(
            SHELL,
            "Shell",
            CREATE,
            Icons.Outlined.Inventory2,
            forSelection = true,
            available = { it.onPart { session -> session.pickedFaces().isNotEmpty() || session.pickedBodies().isNotEmpty() } },
        ) { it.session.shell(it.session.pickedFaces(), it.session.pickedBodies()) },
        Command(
            DRAFT,
            "Draft",
            CREATE,
            Icons.Outlined.Details,
            forSelection = true,
            available = { it.onPart { session -> session.pickedFaces().isNotEmpty() } },
        ) { it.session.draft(it.session.pickedFaces()) },
    ) + listOf(
        // A plane is made a cutting plane, or plain again: one element either way.
        Command(
            CUTTING_PLANE,
            "Make cutting plane",
            CREATE,
            Icons.Outlined.ContentCut,
            forSelection = true,
            available = { it.onPart { session -> session.selectedPlane()?.let { plane -> !session.cuts(plane) } == true } },
        ) { it.session.setCutting(checkNotNull(it.session.selectedPlane()), cutting = true) },
        Command(
            PLAIN_PLANE,
            "Make plain plane",
            CREATE,
            PlaneIcon,
            forSelection = true,
            available = { it.onPart { session -> session.selectedPlane()?.let(session::cuts) == true } },
        ) { it.session.setCutting(checkNotNull(it.session.selectedPlane()), cutting = false) },
        // A piece, or a side's pieces, of a cutting plane or of a feature set apart, kept as one volume again.
        Command(
            KEEP_TOGETHER,
            "Keep pieces together",
            SELECTION,
            Icons.AutoMirrored.Outlined.CallMerge,
            forSelection = true,
            available = { it.onPart { session -> session.piecesApart() != null } },
        ) { it.session.keepPiecesTogether() },
        Command(
            CUT_WITH_FACE,
            "Cut with this face",
            CREATE,
            Icons.Outlined.ContentCut,
            forSelection = true,
            available = { it.onPart { session -> session.flatFacePicked() != null } },
        ) { it.session.cutWith(checkNotNull(it.session.flatFacePicked())) },
    ) + listOf(
        Triple(PATTERN, "Pattern", Icons.Outlined.ViewWeek) to Session::pattern,
        Triple(MIRROR, "Mirror", Icons.Outlined.Flip) to Session::mirror,
    ).map { (command, repeat) ->
        val (id, title, icon) = command
        Command(id, title, CREATE, icon, forSelection = true, available = { it.onPart { session -> session.pickedVolume() != null } }) {
            repeat(it.session, checkNotNull(it.session.pickedVolume()))
        }
    } + Primitive.entries.map { primitive ->
        Command(primitive.id, primitive.title, CREATE, primitive.icon, available = { it.hasPart() }) {
            it.session.add(primitive.base, FeatureDefinition.Extrude(primitive.profile, SIZE, operation = primitive.operation))
        }
    } + listOf(
        // Each placed from what is picked where that places one, else at the origin.
        Command(ADD_PLANE, "Add construction plane", CREATE, iconOf(Datum.Plane()), available = { it.hasPart() }) {
            it.session.add("plane", FeatureDefinition.Construction(ConstructionPicks.planeFrom(it.session)))
        },
        Command(ADD_LINE, "Add construction line", CREATE, iconOf(Datum.Line()), available = { it.hasPart() }) {
            it.session.add("line", FeatureDefinition.Construction(ConstructionPicks.lineFrom(it.session, ray = false)))
        },
        Command(ADD_RAY, "Add construction ray", CREATE, iconOf(Datum.Line(runs = Direction.ALONG)), available = { it.hasPart() }) {
            it.session.add("ray", FeatureDefinition.Construction(ConstructionPicks.lineFrom(it.session, ray = true)))
        },
        Command(ADD_POINT, "Add construction point", CREATE, iconOf(Datum.Point()), available = { it.hasPart() }) {
            it.session.add("point", FeatureDefinition.Construction(ConstructionPicks.pointFrom(it.session)))
        },
        placing(PLANE_ON_FACE, "Construction plane on this face", iconOf(Datum.Plane()), "plane") { part ->
            part.pickedFace()?.let(ConstructionPicks::planeOn)
        },
        placing(PLANE_THROUGH_POINTS, "Construction plane through these points", iconOf(Datum.Plane()), "plane") { part ->
            ConstructionPicks.planeThrough(part.pickedPoints())
        },
        placing(LINE_ALONG_EDGE, "Construction line along this edge", iconOf(Datum.Line()), "line") { part ->
            part.pickedEdge()?.let(ConstructionPicks::lineAlong)
        },
        placing(LINE_THROUGH_POINT, "Construction line through this point", iconOf(Datum.Line()), "line") { part ->
            part.pickedPoints().singleOrNull()?.let(ConstructionPicks::lineThrough)
        },
        placing(POINT_AT_CORNER, "Construction point here", iconOf(Datum.Point()), "point") { part ->
            part.pickedPoints().singleOrNull()?.let(ConstructionPicks::pointAt)
        },
    ) + StandardView.entries.map { view ->
        Command(viewCommand(view), "${view.title} view", VIEW, Icons.Outlined._3dRotation, available = { it.hasPart() }) {
            it.session.view.turning = view.direction
        }
    } + SketchCommands.ALL

    /** The menu's groups, in order, a divider between each. */
    val MENU: List<List<String>> = listOf(
        listOf(NEW_TAB, NEW_DOCUMENT, OPEN, SAVE, SAVE_AS, SAVE_AS_STEP, SAVE_AS_STEPX, CLOSE_TAB),
        listOf(UNDO, REDO, DELETE),
        listOf(ADD_PART, NEW_ELEMENT, EDIT_ELEMENT, SketchCommands.NEW_SKETCH, SketchCommands.EXTRUDE, BACK),
        listOf(ADD_BOX, ADD_CYLINDER, ADD_PLANE, ADD_LINE, ADD_RAY, ADD_POINT),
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
    BOSS(Commands.ADD_TO_BOX, "Add a box onto it", Icons.Outlined.AddBox, "boss", ProfileDefinition.Rectangle(SIZE, SIZE), Operation.Add()),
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
            Commands.NEW_DOCUMENT to "Ctrl+N",
            Commands.CLOSE_TAB to "Ctrl+W",
            Commands.OPEN to "Ctrl+O",
            Commands.SAVE to "Ctrl+S",
            Commands.SAVE_AS to "Ctrl+Shift+S",
            Commands.SETTINGS to "Ctrl+,",
            Commands.UNDO to "Ctrl+Z",
            Commands.REDO to "Ctrl+Y",
            Commands.DELETE to "Delete",
            Commands.COPY to "Ctrl+C",
            Commands.PASTE to "Ctrl+V",
            Commands.PALETTE to "Ctrl+Space",
            Commands.FRAME_ALL to "F",
            Commands.FRAME_SELECTION to "Shift+F",
            Commands.SHOW_ALL to "Shift+H",
            Commands.BACK to "Escape",
            Commands.PREVIOUS to "Alt+Left",
            Commands.NEXT to "Alt+Right",
            SketchCommands.EXTRUDE to "E",
            SketchCommands.toolCommand(SketchTool.SELECT) to "S",
            SketchCommands.toolCommand(SketchTool.LINE) to "L",
            SketchCommands.toolCommand(SketchTool.RECTANGLE) to "R",
            SketchCommands.toolCommand(SketchTool.CIRCLE) to "C",
            SketchCommands.toolCommand(SketchTool.ARC) to "A",
            SketchCommands.toolCommand(SketchTool.TRIM) to "T",
            SketchCommands.CONSTRUCTION to "X",
            SketchCommands.constraintCommand(ConstraintKind.DIMENSION) to "D",
            Commands.EDIT_ELEMENT to "Enter",
            Commands.RENAME to "F2",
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
