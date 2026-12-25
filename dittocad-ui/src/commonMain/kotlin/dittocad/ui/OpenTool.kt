package dittocad.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.Part
import dittocad.model.document.locationHolderOf
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.direction
import dittocad.model.evaluation.makerOf

/**
 * A tool open in the part, waiting for the user (docs/ux-standards.md §8): the move tool, or a handle, an extrusion's
 * extent or a path waiting for a pick on the model. Each shows in the inspector, whatever is selected, with what it
 * waits for and its Apply and Cancel, each named with its key, until it is applied or cancelled.
 */
sealed interface OpenTool {
    /** Its name, at the head of its panel. */
    val title: String

    /** What it waits for or does, in a line. */
    val says: String

    /** Whether Apply has something to make: a tool waiting for a pick has not, until the pick makes it. */
    val applies: Boolean

    data class Move(val tool: MoveTool) : OpenTool {
        override val title: String get() = tool.handle.title
        override val says: String get() = when {
            tool.pointing && tool.from == null -> PICK_FROM
            tool.pointing -> PICK_TO
            tool.waitingFor == Waiting.ORIGIN -> PICK_ORIGIN
            tool.waitingFor == Waiting.AXIS -> PICK_AXIS_LINE
            tool.waitingFor == Waiting.PIVOT -> PICK_PIVOT_POINT
            else -> MOVE_TOOL_SAYS
        }
        override val applies: Boolean get() = true
    }

    /** The cut tool: the volumes picked, cut with a plane, a flat face or a profile once it has one. */
    data class Cut(val tool: CutTool) : OpenTool {
        override val title: String get() = CUT_TITLE
        override val says: String get() = if (tool.cutter == null) PICK_CUTTER else CUT_TOOL_SAYS
        override val applies: Boolean get() = tool.cut != null
    }

    /** A construction tool open as an operation: what it waits for, until its picks place something. */
    data class Construct(val tool: ConstructTool) : OpenTool {
        override val title: String get() = tool.tool.title
        override val says: String get() = if (tool.made == null) tool.needs else CONSTRUCT_SAYS
        override val applies: Boolean get() = tool.made != null
    }

    /** A tool chosen with nothing it works on picked, waiting for its picks; it runs once they are enough. */
    data class Awaiting(val tool: WaitingTool) : OpenTool {
        override val title: String get() = tool.command.title
        override val says: String get() = tool.needs
        override val applies: Boolean get() = false
    }

    /** A handle clicked, waiting for what its size reaches to. */
    data object Reach : OpenTool {
        override val title = Language.spoken.reach()
        override val says = Language.spoken.clickAVertexAnEdgeOr()
        override val applies = false
    }

    /** An extrusion, a mirror or a script waiting for a flat face. */
    data object PickFace : OpenTool {
        override val title = Language.spoken.pickAFace()
        override val says = Language.spoken.clickAFlatFaceOnThe()
        override val applies = false
    }

    /** A face rotation's Axis field waiting for a straight edge, a round face or a construction line clicked. */
    data object PickAxis : OpenTool {
        override val title get() = Language.spoken.pickAnAxis()
        override val says get() = PICK_AXIS_LINE
        override val applies = false
    }

    /**
     * A feature open in its own context, as a fillet is as it is made: each edge, face or volume clicked is added to it
     * or taken from it until it is applied, kept as it is now, or cancelled, all done in it taken back.
     */
    data class Operation(val feature: FeatureId, override val title: String, override val says: String) : OpenTool {
        // Named by its kind as it opens: what it is made around, which an edit of it changes, is not the tool's.
        constructor(feature: Feature) :
            this(feature.id, kindOf(feature), if (feature.definition is LoftFeature) LOFT_SAYS else OPERATION_SAYS)

        override val applies: Boolean get() = true
    }

    /** A sweep or a pattern waiting for the curves of its path. */
    data object PickCurves : OpenTool {
        override val title = Language.spoken.pickAPath()
        override val says = Language.spoken.clickTheCurvesOfASketch()
        override val applies = false
    }
}

/**
 * The tool open in the part, where one is: the move tool first, then whatever waits for a pick on the model. A feature
 * open in its context that waits for a pick of its own, as a pattern made without its line does, is that feature's tool:
 * the pick is one more input to it, and Enter applies it as it stands.
 */
internal fun Session.openTool(): OpenTool? = view.tool?.let(OpenTool::Move) ?: view.cut?.let(OpenTool::Cut)
    ?: view.construct?.let(OpenTool::Construct) ?: view.waiting?.let(OpenTool::Awaiting) ?: when {
    view.reaching != null -> OpenTool.Reach
    view.pickingFace != null && view.pickingAxisOf != null -> OpenTool.PickAxis
    view.pickingFace != null && view.pickingFace != view.inContext?.feature -> OpenTool.PickFace
    view.pickingCurves != null && view.pickingCurves?.feature != view.inContext?.feature -> OpenTool.PickCurves
    view.sketch.feature == null -> view.inContext?.let { part.featureOrNull(it.feature) }?.let { OpenTool.Operation(it) }
    else -> null
}

/**
 * Whether the inspector shows what is picked under the open tool's head: not while a tool takes the picks as its own
 * inputs, a construction tool or one waiting for its picks, whose clicks belong to it alone (owner, 2026-11-20). A
 * feature open in its context is what is picked, its values shown.
 */
internal val Session.inspectsPicks: Boolean get() = openTool().let { it !is OpenTool.Construct && it !is OpenTool.Awaiting }

/**
 * Closes the tool open where [command] is the one that opens it, as choosing it again by its button or its key does
 * (owner, 2026-11-20): what it made is kept and one waiting for picks is cancelled, as leaving it does. Returns whether it did.
 */
internal fun Session.closesTool(command: String): Boolean {
    val opens = when (val tool = openTool()) {
        is OpenTool.Construct -> command == tool.tool.tool.tool || command == tool.tool.tool.opener?.id
        is OpenTool.Awaiting -> command == tool.tool.command.id
        else -> false
    }
    if (opens) leaveTool()
    return opens
}

/**
 * Whether a tool is open whose Apply and Cancel Enter and Escape do: the move or the cut tool, or a feature open in its
 * own context with no sketch open in it.
 */
internal val Session.toolOpen: Boolean get() = inTool || openTool() is OpenTool.Operation

/** Whether what is open only waits for a pick on the model, a handle's reach, a face or a path: ended by a step back. */
internal val Session.waitsForPick: Boolean get() = openTool().let {
    it == OpenTool.Reach || it == OpenTool.PickFace || it == OpenTool.PickAxis || it == OpenTool.PickCurves || it is OpenTool.Awaiting
}

/**
 * Whether undo leaves the tool open, all it did not yet applied taken back as Escape does, rather than undo a step: any
 * tool whose work is not yet an edit, a command waiting for its picks too. A feature open in its context has each change
 * a step already, its making too: undo takes those back one by one, and leaves it once none is left since it opened.
 */
internal val Session.undoLeavesTool: Boolean get() = when (openTool()) {
    is OpenTool.Awaiting -> true
    is OpenTool.Operation -> historyLength <= (operationFrom ?: 0)
    else -> inTool
}

/** Whether undo does anything: an edit to undo, or a tool open to leave. */
val Session.undoes: Boolean get() = canUndo || toolOpen || waitsForPick

/** Applies the tool open, as Enter or Apply does: its work becomes one edit; one waiting for a pick has nothing to make yet. */
fun Session.applyTool() {
    when (openTool()) {
        is OpenTool.Move -> applyMove()
        is OpenTool.Cut -> applyCut()
        is OpenTool.Construct -> applyConstruct()
        is OpenTool.Operation -> applyOperation()
        else -> Unit
    }
}

/**
 * Cancels the tool open, as Escape, a right click or Cancel does: all it did is taken back and it closes, nothing waiting
 * for a pick, the part back to plain picking (owner, 2026-11-16).
 */
fun Session.cancelTool() {
    when (openTool()) {
        is OpenTool.Move -> cancelMove()
        is OpenTool.Cut -> cancelCut()
        is OpenTool.Construct -> cancelConstruct()
        is OpenTool.Awaiting -> cancelWaiting()
        is OpenTool.Operation -> cancelOperation()
        OpenTool.Reach -> view.reaching = null
        OpenTool.PickFace, OpenTool.PickAxis -> {
            view.pickingFace = null
            view.pickingInput = null
        }
        OpenTool.PickCurves -> stopPickingCurves()
        null -> Unit
    }
}

/**
 * Ends the tool open because the user went somewhere else: another edit context, a part or the document whole, another
 * tab, another tool. What it has to apply is applied, as clicking away from a move keeps it; a tool with nothing to apply
 * yet, one waiting for a pick, is cancelled. Every tool ends this one way, so none is ever left open, half done, behind
 * the user's back (report 590).
 */
fun Session.leaveTool() {
    if (view.leavingTool) return
    val tool = openTool() ?: return
    view.leavingTool = true
    try {
        if (tool.applies) applyTool() else cancelTool()
        // One whose Apply could not make what it shows is taken back whole: it never stays open. Only that one: a tool
        // under it, as a feature open in its own context under the move tool, is left as it is, never taken back with
        // what was just applied.
        if (openTool() == tool) cancelTool()
    } finally {
        view.leavingTool = false
    }
}

/** Keeps the feature open in its own context as it is now and leaves its context, the feature picked. */
private fun Session.applyOperation() {
    val feature = view.operation ?: return
    // What cannot be made is not applied: the tool stays open, its values there to change and its picks to make, the
    // reason said in its panel (report 637); the heads-up says only what failed.
    (evaluation.outcomes[feature] as? FeatureOutcome.Failed)?.let { return view.announce(failureOf(it.problem, fixing = false).what) }
    whyNotMade(feature)?.let { why ->
        cancelOperation()
        return view.announce(why)
    }
    val from = operationFrom
    val pickedBefore = making?.takeIf { feature in it.features }?.from ?: Selection.Empty
    val asMade = operationMaking
    endOwnWait(feature)
    view.enter(view.editing)
    val placed = facesPlacedOf(feature)
    if (placed == null) {
        view.select(Selection.Feature(feature))
        return from?.let { appliedOperation(feature, it, pickedBefore, asMade) } ?: Unit
    }
    // Every face it moved is held by its own volume: their places moved, the move is no element (report 166), all the
    // tool did still one step to undo.
    val picked = making?.from
    changeDocument(placed)
    from?.let(oneStep::since)
    picked?.let(view::select)
}

/** Takes back all done in the feature open in its own context, its making too where it opened as made, and leaves it. */
internal fun Session.cancelOperation() {
    val from = operationFrom ?: return
    view.operation?.let(::endOwnWait)
    // What it was made from is picked again, as if it had never been made.
    val picked = making?.takeIf { view.operation in it.features }?.from
    view.opening = null
    if (historyLength > from) undo(historyLength - from, forget = true, asTool = true)
    made = null
    making = null
    view.enter(view.editing)
    picked?.let(view::select)
}

/** Ends a wait for a pick that [feature], open in its context, has of its own, as its tool ends. */
private fun Session.endOwnWait(feature: FeatureId) {
    if (view.pickingFace == feature) view.pickingFace = null
    if (view.pickingCurves?.feature == feature) view.pickingCurves = null
}

/** The keys a command is bound to, as the keymap writes them, for buttons to name; null for a command without. */
val LocalKeys = staticCompositionLocalOf<(String) -> String?> { { null } }

/**
 * The head of an open tool's panel: its name, what it waits for, then Apply and Cancel, each with its key, Apply shown
 * but not offered while there is nothing to apply, so the buttons never move.
 */
@Composable
internal fun ToolHead(session: Session, tool: OpenTool, head: (@Composable () -> Unit)? = null) {
    // A feature open as a tool is named by the panel's title already: its kind again under it says nothing more.
    if (tool is OpenTool.Operation) {
        Caption(tool.says, Modifier.padding(vertical = 4.dp).testTag(TOOL_PANEL))
    } else {
        // A tool of several modes is headed by its modes' toggle, which names the one it is in.
        head?.invoke() ?: Heading(tool.title, Modifier.testTag(TOOL_PANEL))
        // A tool that waits for nothing says nothing: its handle and its values speak for it.
        if (tool.says.isNotEmpty()) Caption(tool.says, Modifier.padding(vertical = 4.dp))
    }
    ToolPicksRow(session)
    ToolButtons(session, tool)
    // How a click on an edge picks, in a tool that picks edges: never a value of what the tool makes.
    if (watched(session) { session.picksEdges }) TangentPickSwitch(session)
}

/**
 * Apply and Cancel of [tool]: each button says its word alone, the keys that do it, as the keymap binds them, in its
 * tooltip (owner, 2026-11-20: no key in a button's label). Apply is the main action, drawn as every main action is (a
 * failure's first fix, Unlock); Cancel is a plain one, as Dismiss is (regression case 695).
 */
@Composable
internal fun ToolButtons(session: Session, tool: OpenTool) {
    val keys = LocalKeys.current
    val (apply, cancel) = toolButtons(tool, keys)
    InspectorButtons {
        InspectorAction(apply.word, Icons.Outlined.CheckCircle, enabled = tool.applies, tip = apply.tip, main = apply.main) {
            session.applyTool()
        }
        InspectorAction(cancel.word, Icons.Outlined.Close, tip = cancel.tip, main = cancel.main) { session.cancelTool() }
    }
}

/** A tool's button as drawn: its [word], its [tip], and whether it is the [main] action, filled in the accent. */
internal data class ToolButtonLook(val word: String, val tip: String, val main: Boolean)

/** Apply's and Cancel's looks for [tool], the keys [keys] finds for each in the tooltip alone. */
internal fun toolButtons(tool: OpenTool, keys: (String) -> String?): Pair<ToolButtonLook, ToolButtonLook> {
    // A pick waited for is let go of by a step back; a tool that changes the document is cancelled whole.
    val waitsOnly = tool == OpenTool.Reach || tool == OpenTool.PickFace || tool == OpenTool.PickAxis || tool == OpenTool.PickCurves
    val cancelKeys = if (waitsOnly) Commands.BACK else MoveCommands.TOOL_CANCEL
    return ToolButtonLook(APPLY, withKeys(APPLY, keys(MoveCommands.TOOL_APPLY)), main = true) to
        ToolButtonLook(CANCEL, withKeys(CANCEL, keys(cancelKeys)), main = false)
}

/** [title] with the keys that do it, "Apply (Enter)", or alone where none do: for a tooltip, never a label. */
fun withKeys(title: String, keys: String?): String = keys?.let { "$title ($it)" } ?: title

/** Marks the head of an open tool's panel. */
const val TOOL_PANEL = "tool-panel"

/** What the cut tool says once it has what it cuts with. */
val CUT_TOOL_SAYS: String get() = Language.spoken.applyToCutOrPickAnother()

/** What a construction way open as an operation says once its picks place something. */
val CONSTRUCT_SAYS: String get() = Language.spoken.applyToPlaceItOrClick()

/** What a feature open in its own context says. */
val OPERATION_SAYS: String get() = Language.spoken.clickEdgesFacesOrVolumesTo()

/** What a loft open in its own context says. */
val LOFT_SAYS: String get() = Language.spoken.clickSketchRegionsOrFlatFacesTo()

/** What the move tool says while it waits for nothing: nothing, its handle and its values being there to use. */
const val MOVE_TOOL_SAYS = ""

/**
 * Why [feature], applied, is not made, as a tool with nothing to apply: a blend with every pick taken out, or a face just
 * taken to move and moved nowhere. Null where it is made.
 */
private fun Session.whyNotMade(feature: FeatureId): String? {
    val kind = part.featureOrNull(feature)?.let(::kindOf).toString()
    return when {
        (definitionOf(feature) as? BlendFeature)?.isEmpty == true -> Language.spoken.nothingPickedNoMade(kind)
        operationMaking && movesNowhere(feature) -> Language.spoken.nothingToChangeNoMade(kind)
        else -> null
    }
}

/** Whether [feature] is a move of faces that takes them no distance and turns and places none. */
private fun Session.movesNowhere(feature: FeatureId): Boolean = (definitionOf(feature) as? FaceMoveFeature)?.let { move ->
    move.rotations.isEmpty() && move.locations.isEmpty() && lengthOf(move.distance, emptyMap()) == 0.0
} == true

/**
 * The document with [feature], a move of several faces each along its own normal by one distance, taken out and each
 * face's own place moved so instead, where every face is a flat face its own volume holds the place of, the move
 * turning none and holding no place of its own: pulled together, they still only change sizes their volumes have.
 * Null where it is any other, or a face is not so held.
 */
private fun Session.facesPlacedOf(feature: FeatureId): Document? {
    val move = (definitionOf(feature) as? FaceMoveFeature)?.takeIf { it.body == null && it.rotations.isEmpty() && it.locations.isEmpty() }
    val distance = move?.let { lengthOf(it.distance, evaluation.parameters.inScope) } ?: return null
    val without = document.updatingPart(active) { it.copy(features = it.features.filterNot { kept -> kept.id == feature }) }
    val held = without.partsById[active] ?: return null
    return move.faces.fold<FaceReference, Document?>(without) { so, face -> so?.let { placedFace(it, held, face, distance) } }
}

/** [document] with [face]'s own place moved [distance] along its normal, where [held] holds it on the volume that made it. */
private fun Session.placedFace(document: Document, held: Part, face: FaceReference, distance: Double): Document? {
    val name = FaceName(face.value)
    // Found on the solid where it stands, its normal alone carried into the part.
    val (volume, shown) = evaluation.bodies.values.firstNotNullOfOrNull { volume -> volume.solid.faceNamed(name)?.let { volume to it } }
        ?.takeIf { it.second.surface is Plane } ?: return null
    val own = held.featureOrNull(makerOf(name))
    val holds = own != null && held.locationHolderOf(face)?.id == own.id && faceMoveLevel(name) == own.element
    val normal = shown.normalAt(shown.edges.first().midpoint).let(volume::direction)
    return if (holds) faceMoved(document, Mover.Face(face, null), normal * distance) else null
}
