package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Rotate90DegreesCcw
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.UnfoldMore
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.viewport.VertexKey

/**
 * The move tool, opened with its arrows or its rings on what is picked, or switched between them while it is open, and
 * the scale tool, opened on one volume; applied, its work one edit, or cancelled, all it did taken back.
 */
object MoveCommands {
    const val MOVE = "feature.move"
    const val ROTATE = "feature.rotate"
    const val SCALE = "feature.scale"
    const val TOOL_APPLY = "tool.apply"
    const val TOOL_CANCEL = "tool.cancel"
    const val TOOL_HANDLE = "tool.switch-handle"
    const val SET_ORIGIN = "feature.set-origin"

    private val EDIT: String get() = Language.spoken.edit()

    /** What Move is called with two points picked: the first's volume moved to put it on the second. */
    val POINT_TO_POINT: String get() = Language.spoken.movePointToPoint()

    private fun Workspace.canMove() = front?.movesPicked() == true

    private fun Workspace.inTool() = front?.toolOpen == true

    private fun Workspace.inMoveTool() = front?.view?.tool != null

    /** What the move tool moves and rotates: faces, volumes, elements and parts. */
    private val MOVED = setOf(PickKind.FACE, PickKind.VOLUME, PickKind.FEATURE, PickKind.ELEMENT, PickKind.PART)

    val ALL: List<Command> get() = listOf(
        Command(
            MOVE,
            ToolHandle.MOVE.title,
            EDIT,
            Icons.Outlined.OpenWith,
            forSelection = true,
            available = { it.canMove() },
            looks = { workspace ->
                workspace.front?.let { session ->
                    when {
                        session.movesPointToPoint() -> Look(POINT_TO_POINT, Icons.Outlined.OpenWith)
                        session.faceToMove() != null -> null
                        session.movesFaces() -> Look(MOVE_FACE, Icons.Outlined.UnfoldMore)
                        else -> null
                    }
                }
            },
            needs = Language.spoken.aVolumeAFaceOrTwo(),
            inputs = listOf(ToolInput.Picks(MOVED + PickKind.VERTEX, Language.spoken.pickWhatToMove())),
        ) { workspace ->
            // One Move for whatever is picked (regression case 649): one face in the move tool, its own location and rotation;
            // several faces along their normals; volumes in the move tool.
            val session = checkNotNull(workspace.front)
            when {
                session.faceToMove() != null -> session.openFaceMove(ToolHandle.MOVE)
                session.movesFaces() -> session.pressOrPull(checkNotNull(session.facesToMove()))
                else -> session.openMove(ToolHandle.MOVE)
            }
        },
        Command(
            ROTATE,
            ToolHandle.ROTATE.title,
            EDIT,
            Icons.Outlined.Rotate90DegreesCcw,
            forSelection = true,
            available = { it.front?.canRotate() == true },
            inputs = listOf(ToolInput.Picks(MOVED, Language.spoken.pickWhatToRotate())),
        ) {
            it.front?.openMove(ToolHandle.ROTATE)
        },
        // Found by its name, its key and the right-click menu, never on the action bar: a size is set by its own value,
        // and a scale is for what has none to set, as a volume read from a file in the wrong unit.
        Command(
            SCALE,
            ToolHandle.SCALE.title,
            EDIT,
            Icons.Outlined.OpenInFull,
            forSelection = true,
            available = { it.front?.canScale() == true },
            inBar = false,
            inputs = listOf(ToolInput.Picks(setOf(PickKind.VOLUME, PickKind.FEATURE), Language.spoken.pickAVolumeToScale())),
        ) {
            it.front?.openMove(ToolHandle.SCALE)
        },
        // Its own origin, which it rotates and scales about, set on the model, nothing moved (owner, 2026-11-18).
        Command(
            SET_ORIGIN,
            SET_ORIGIN_TITLE,
            EDIT,
            Icons.Outlined.MyLocation,
            forSelection = true,
            available = { it.front?.canSetOrigin() == true },
            inputs = listOf(ToolInput.Picks(MOVED, Language.spoken.pickWhatToSetTheOrigin())),
        ) {
            it.front?.openSetOrigin()
        },
        Command(TOOL_APPLY, APPLY, EDIT, Icons.Outlined.CheckCircle, available = { it.inTool() }) { it.front?.applyTool() },
        Command(TOOL_CANCEL, CANCEL, EDIT, Icons.Outlined.Close, available = { it.inTool() }) {
            // A handle waiting for a click is backed out of first, one layer a press.
            it.front?.let { session -> if (!session.backOutOfReach()) session.cancelTool() }
        },
        Command(
            TOOL_HANDLE,
            Language.spoken.switchBetweenMovingAndRotating(),
            EDIT,
            Icons.Outlined.SwapHoriz,
            available = { it.inMoveTool() },
        ) {
            it.front?.cycleMoveHandle()
        },
    )
}

/**
 * Whether the move tool can open on what is picked with its rings, or is open: two points move point to point, and
 * never turn.
 */
internal fun Session.canRotate(): Boolean = view.tool != null ||
    (!inTool && view.sketch.feature == null && (volumesPicked() || constructionPicked().let { it != null && it.datum !is Datum.Point })) ||
    faceToTurn() != null

/** Whether one thing with an origin of its own is picked, an element or a volume, and no tool is open. */
internal fun Session.canSetOrigin(): Boolean = view.tool == null && !inTool && view.sketch.feature == null &&
    view.selection.let { it is Selection.Body || it is Selection.Feature || it is Selection.Element } &&
    moversOf().singleOrNull().let { it != null && it !is Mover.Part && !isConstruction(it) }

/** Opens the move tool on what is picked, waiting for the place its origin goes. */
internal fun Session.openSetOrigin() {
    openMove(ToolHandle.MOVE)
    view.tool?.waitingFor = Waiting.ORIGIN
}

/** Set origin, as menus name it. */
val SET_ORIGIN_TITLE: String get() = Language.spoken.setOrigin()

/** Whether the scale tool can open on what is picked, or is open: one whole volume alone, and no other tool open. */
internal fun Session.canScale(): Boolean = view.tool?.handle == ToolHandle.SCALE ||
    (!inTool && view.sketch.feature == null && volumesPicked() && scales(moversOf()))

/** Whether what is picked is two points, and Move moves the first's volume to put it on the second. */
internal fun Session.movesPointToPoint(): Boolean = view.tool == null && view.sketch.feature == null && twoPointsPicked() != null

/** Whether whole volumes a move can carry are picked, and nothing else: no faces, edges or vertices of them, no construction. */
internal fun Session.volumesPicked(): Boolean = view.selection.picks.each().isEmpty() && !view.selection.picksOnModel &&
    // Each row picked moves, so none is left behind: construction geometry beside a volume is not carried.
    view.selection.rows.all { movableBodies(it).isNotEmpty() }

/** The construction plane, line or point picked alone, where a move can carry it; null for any other pick. */
private fun Session.constructionPicked(): ConstructionFeature? = (view.selection as? Selection.Feature)
    ?.takeIf { moversOf(it).isNotEmpty() }?.let { part.featureOrNull(it.id)?.definition as? ConstructionFeature }

/** Whether Move moves what is picked: the move tool's volumes or points ([canMove]), or faces along their normals. */
internal fun Session.movesPicked(): Boolean = canMove() || movesFaces()

/** Whether Move moves the faces picked, along their normals, as Move face: out of a sketch and any tool. */
internal fun Session.movesFaces(): Boolean = !canMove() && view.sketch.feature == null && facesToMove() != null

/** What Move is called with faces picked. */
val MOVE_FACE: String get() = Language.spoken.moveFace()

/**
 * Whether the move tool can open on what is picked, or is open: on whole volumes (a volume, an element, a part, rows),
 * on a construction plane, line or point alone that no link holds, never on a face, an edge or a vertex of one, which
 * Move moves as Move face; on two points, point to point.
 */
internal fun Session.canMove(): Boolean = view.tool != null ||
    (!inTool && view.sketch.feature == null && (volumesPicked() || constructionPicked() != null || twoPointsPicked() != null))

/** The two points picked, for point to point, where the first is on a volume a move can carry. */
internal fun Session.twoPointsPicked(): Pair<VertexKey, VertexKey>? = (view.selection as? Selection.Vertices)?.vertices
    ?.takeIf { it.size == 2 && BodyId(it[0].body) in movableBodies(Selection.Body(BodyId(it[0].body))) }?.let { it[0] to it[1] }
