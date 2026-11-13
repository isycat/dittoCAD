package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Architecture
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.DraftFeature
import dittocad.model.document.Drawing
import dittocad.model.document.DrawingId
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.word
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Marks the field a row's name is renamed in, in place. */
const val ROW_RENAME = "row-rename"

/** Marks where a carried row would go between others in the elements panel. */
const val ROW_PLACE = "row-place"

/** Marks each part's row in the elements panel, each element's, and each volume's. */
const val PART_ROW = "part-row"
const val ELEMENT_ROW = "element-row"
const val VOLUME_ROW = "volume-row"
const val PIECE_ROW = "piece-row"
const val DRAWING_ROW = "drawing-row"

/** A volume shaping a body: the feature whose volume it is, and whether it adds to the body or takes from it. */
data class Volume(val feature: FeatureId, val adds: Boolean)

/** A body and the volumes it is made of, in the order they applied. */
data class Composition(val body: BodyId, val volumes: List<Volume>)

/**
 * The part's bodies, each with the volumes it is made of, read from what each feature did when it applied: the volume
 * that made it, those added to it, with what the bodies an add merged into it were made of, and those cut from it.
 */
fun compositionOf(part: Part, evaluation: Evaluation): List<Composition> {
    val features = part.features.associateBy { it.id }
    val made = evaluation.order.fold(emptyMap<BodyId, List<Volume>>()) { volumes, id ->
        val done = evaluation.outcomes[id] as? FeatureOutcome.Done ?: return@fold volumes
        val adding = features[id]?.let(::addsTo) == true
        val volume = Volume(id, adds = adding || done.created.isNotEmpty())
        val merged = if (adding) done.removed.flatMap { volumes[it].orEmpty() } else emptyList()
        val modified = done.modified.mapIndexed { index, body ->
            body to volumes[body].orEmpty() + (if (index == 0) merged else emptyList()) + volume
        }
        volumes - done.removed.toSet() + done.created.associateWith { listOf(volume) } + modified
    }
    return evaluation.bodies.keys.sorted().map { Composition(it, made[it].orEmpty()) }
}

private fun addsTo(feature: Feature): Boolean = feature.definition.operation is Operation.Add

/** What a feature does, in a word. */
fun kindOf(feature: Feature): String = when (val definition = feature.definition) {
    // What it does to the bodies is its icon's to say, as an extrusion's is.
    is CodeFeature -> "code"
    is SketchFeature -> "sketch"
    is FaceMoveFeature -> definition.word
    is BlendFeature -> definition.shape.word
    is RevolveFeature -> "revolve"
    is SweepFeature -> "sweep"
    is PatternFeature -> "pattern"
    is MirrorFeature -> "mirror"
    is ShellFeature -> "shell"
    is DraftFeature -> "draft"
    is FaceTurnFeature -> "turn"
    is FaceConstraintFeature -> definition.holds.word
    // A solid read from a file is a solid, as it is: where it came from is its history, not its kind (owner, 2026-11-12).
    is ImportedFeature -> "solid"
    // A cut with a plane is a cut, as any is.
    is PlaneCutFeature -> "cut"
    is ConstructionFeature -> when (definition.datum) {
        is Datum.Plane -> "plane"
        is Datum.Line -> "line"
        is Datum.ThroughPoints, is Datum.OnFace, is Datum.Fixed -> "plane"
        is Datum.Point -> "point"
    }
    // An extrusion that cuts, adds or intersects is an extrusion all the same (owner report 215); its icon says which.
    is ExtrudeFeature -> "extrude"
}

/** Opens the part's right-button menu at a place in the window, for what was just picked. */
val LocalRowMenu = staticCompositionLocalOf<(Offset) -> Unit> { {} }

/**
 * The elements panel: the document's parts, and under the one being edited what it, or the element being edited in
 * place, is composed of, not its history. Each part is opened for editing with its edit button or a double click. Its
 * elements come first, each opened in place the same way, then its own volumes in the order they apply, those that add
 * and those that take away, each with its state. What each part, element and volume shows, its bodies and its
 * construction geometry, is hidden and shown from its row. Pointing at a row lights what it stands for in the viewport, and a click selects it.
 */
@Composable
fun ElementsContent(session: Session, openDrawing: (DrawingId) -> Unit = {}) {
    // Elements stand folded until opened; one something is carried into opens to show it.
    val opened = remember { mutableStateMapOf<ElementId, Boolean>() }
    // What is to be renamed is shown to rename in: every element round it opens.
    LaunchedEffect(session.view.renaming) {
        val part = session.part
        val around = when (val renaming = session.view.renaming) {
            is Selection.Element -> part.ancestors(renaming.id)
            is Selection.Feature -> part.features.firstOrNull { it.id == renaming.id }?.element?.let { listOf(it) + part.ancestors(it) }
            else -> null
        }
        around?.forEach { opened[it] = true }
    }
    val carry = remember(session) { RowCarry(session) { opened[it] = true } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    CompositionLocalProvider(LocalRowCarry provides carry) {
        Box(Modifier.onGloballyPositioned { origin = it.positionInWindow() }) {
            HintedColumn(MaterialTheme.colorScheme.surfaceContainer, Modifier.padding(horizontal = 6.dp)) {
                session.document.parts.forEach { part ->
                    val editing = session.view.inPart && part.id == session.active
                    PartRow(session, part, editing)
                    if (editing) ScopeRows(session, session.view.editing, depth = 1, opened)
                }
                // The document's drawings after its parts, each opened in a tab of its own.
                session.document.drawings.forEach { drawing -> DrawingRow(drawing) { openDrawing(drawing.id) } }
            }
            // Where a carried row would go between others.
            val accent = MaterialTheme.colorScheme.primary
            carry.line?.let { (start, length) ->
                Canvas(Modifier.matchParentSize().testTag(ROW_PLACE)) {
                    val at = start - origin
                    drawLine(accent, at, at + Offset(length, 0f), PLACE_LINE.toPx(), StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun DrawingRow(drawing: Drawing, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT).clip(MaterialTheme.shapes.small).clickable(onClick = open)
            .testTag("$DRAWING_ROW:${drawing.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(Icons.Outlined.Architecture, MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            drawing.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        PanelButton(Icons.Outlined.Edit, "Open", onClick = open)
    }
}

@Composable
private fun PartRow(session: Session, part: Part, editing: Boolean) {
    val shown = session.view.shownBy(Selection.Part(part.id))
    val hidden = session.view.isHidden(shown)
    val colors = MaterialTheme.colorScheme
    val opens = { session.view.enterPart(part.id) }
    TreeRow(session, Selection.Part(part.id), PART_ROW, opens = opens, takes = Into(null).takeIf { editing }) {
        RowIcon(Icons.Outlined.ViewInAr, if (editing) colors.primary else colors.onSurfaceVariant)
        RowName(session, Selection.Part(part.id), part.name, Modifier.weight(1f), dim = hidden) { session.renamePart(part.id, it) }
        if (!editing) PanelButton(Icons.Outlined.Edit, "Edit") { session.view.enterPart(part.id) }
        RowEnd { Visibility(session, shown, hidden) }
    }
}

@Composable
private fun ScopeRows(session: Session, scope: ElementId?, depth: Int, opened: MutableMap<ElementId, Boolean>) {
    val part = session.part
    // Sketches first: they are solved before any feature applies, and the features after them sweep them; a sketch inside
    // another stands under it, a step further in. Then the elements and volumes in the order they apply, which dragging
    // their rows sets.
    val listed = session.listed(scope)
    // Looked up by id, never by scanning: a part of thousands of volumes lists them on every edit, as each frame of a drag.
    val sketches = listed.mapNotNull { item -> (item as? Selection.Feature)?.let { part.featureOrNull(it.id) } }
        .filter { it.definition is SketchFeature }
    val sketchIds = sketches.mapTo(HashSet()) { it.id }
    val parentOf = { feature: Feature -> (feature.definition as? SketchFeature)?.sketch?.parent }
    fun nested(parent: FeatureId?, level: Int): List<Pair<Feature, Int>> =
        sketches.filter { sketch -> parentOf(sketch).let { it == parent || (parent == null && it !in sketchIds) } }
            .flatMap { listOf(it to level) + nested(it.id, level + 1) }
    nested(null, 0).forEach { (sketch, level) ->
        VolumeRow(session, sketch, depth + level)
        // The sketch open lists what it is composed of under its own row.
        SketchElementRows(session, sketch.id, STEP * (depth + level))
    }
    // An edit of one piece of a split stands under that piece, on its branch of the fork, not among the rest.
    val pieceEdits = part.features.filter { it.element == scope && pieceOf(it) in session.evaluation.derived }
    val pieceEditIds = pieceEdits.mapTo(HashSet()) { it.id }
    listed.filterNot { item -> item is Selection.Feature && (item.id in sketchIds || item.id in pieceEditIds) }
        .forEach { item ->
            when (item) {
                is Selection.Element -> part.elementsById[item.id]?.let { ElementRows(session, it, depth, opened) }
                is Selection.Feature -> part.featureOrNull(item.id)?.let { feature ->
                    VolumeRow(session, feature, depth)
                    SketchElementRows(session, feature.id, STEP * depth)
                    // A cutting plane's pieces fork after it: they stand under it, and can never be listed before it.
                    PieceRows(session, feature.id, depth + 1, pieceEdits)
                }
                else -> Unit
            }
        }
}

/** [element]'s row, and what it holds below it where it is open. */
@Composable
private fun ElementRows(session: Session, element: Element, depth: Int, opened: MutableMap<ElementId, Boolean>) {
    val open = opened[element.id] == true
    ElementRow(session, element, depth, open) { opened[element.id] = !open }
    if (open) ScopeRows(session, element.id, depth + 1, opened)
}

@Composable
private fun ElementRow(session: Session, element: Element, depth: Int, open: Boolean, toggle: () -> Unit) {
    val shown = session.view.shownBy(Selection.Element(element.id))
    val hidden = session.view.isHidden(shown)
    // An element with nothing in it has no effect, and says so as a suppressed volume does.
    val empty = session.part.within(element.id).let { inside -> session.part.features.none { it.element in inside } }
    TreeRow(
        session,
        Selection.Element(element.id),
        ELEMENT_ROW,
        opens = { session.view.enter(element.id) },
        carries = true,
        takes = Into(element.id),
    ) {
        RowLead(depth) { FoldButton(open, toggle) }
        RowIcon(Icons.Outlined.Category, MaterialTheme.colorScheme.primary)
        RowName(session, Selection.Element(element.id), element.name, Modifier.weight(1f), dim = hidden || empty) {
            session.renameElement(element.id, it)
        }
        PanelButton(Icons.Outlined.Edit, "Edit") { session.view.enter(element.id) }
        RowEnd { Visibility(session, shown, hidden) }
    }
}

@Composable
private fun VolumeRow(session: Session, feature: Feature, depth: Int) {
    val outcome = session.evaluation.outcomes[feature.id]
    val why = when {
        outcome is FeatureOutcome.Failed -> Units.written(outcome.problem.said)
        feature.suppressed -> "suppressed"
        outcome == null -> "not applied"
        else -> null
    }
    val shown = session.view.shownBy(Selection.Feature(feature.id))
    val hidden = session.view.isHidden(shown)
    val sketch = feature.definition is SketchFeature
    val datum = (feature.definition as? ConstructionFeature)?.datum
    val opens = opening(session, Selection.Feature(feature.id))
    // A sketch's row takes another sketch carried to it, to stand inside it.
    val takes = Into(feature.element, feature.id).takeIf { sketch }
    TreeRow(session, Selection.Feature(feature.id), VOLUME_ROW, opens = opens, carries = true, takes = takes) {
        RowLead(depth)
        val failed = outcome is FeatureOutcome.Failed
        val tint = when {
            failed -> MaterialTheme.colorScheme.error
            why != null -> MaterialTheme.colorScheme.outline
            else -> tintOf(feature)
        }
        RowIcon(if (failed) Icons.Outlined.ErrorOutline else iconOf(feature), tint, wordOf(feature))
        Column(Modifier.weight(1f)) {
            RowName(session, Selection.Feature(feature.id), feature.name, dim = why != null || hidden) { name ->
                session.update(feature.id) { it.copy(name = name) }
            }
            why?.let { Caption(it, Modifier.padding(bottom = 4.dp)) }
        }
        LinkMark(session.isLinked(feature.id))
        Caption(kindOf(feature))
        RowEnd {
            val holds = feature.definition as? FaceConstraintFeature
            when {
                // What holds faces to each other shows nothing of its own to hide: it leads to the faces it holds.
                holds != null -> AttachedLink(session, listOf(holds.held, holds.moved))
                // A sketch is no volume: it is drawn while it is edited, and has nothing to hide.
                sketch -> Unit
                else -> Visibility(session, shown, hidden)
            }
        }
    }
}

/** The one piece of a split [feature] acts on alone, if it acts on one alone. */
private fun pieceOf(feature: Feature): BodyId? = (feature.definition as? FaceMoveFeature)?.body

/**
 * The pieces the cutting plane [plane] left, each a derived volume of its own, [depth] steps in; a side that came apart
 * into several holds them in a composite row, folded open. [edits] are the features that act on one piece alone, each
 * listed under it.
 */
@Composable
private fun PieceRows(session: Session, plane: FeatureId, depth: Int, edits: List<Feature>) {
    val pieces = session.evaluation.derived.filterValues { it.by == plane }
    if (pieces.isEmpty()) return
    val folded = remember(plane) { mutableStateMapOf<String, Boolean>() }
    // The pieces of a plane's side may be gathered in a row of their own; all a volume came apart into stand alone.
    pieces.entries.groupBy { (id, derivation) -> derivation.side?.let { derivation.from to it } ?: id }.forEach { (side, members) ->
        val key = "$side"
        PieceSide(
            session,
            members.first().let { (id, derivation) ->
                derivation.side?.let { "${bodyName(session, derivation.from.value)} ${it.word}" }
                    ?: bodyName(session, id.value)
            },
            members.map { it.key },
            depth,
            edits,
            folded[key] != true,
        ) {
            folded[key] = folded[key] != true
        }
    }
}

/** The pieces one side of a split left: one alone as its row, several in a composite row named [name] that folds them. */
@Composable
private fun PieceSide(
    session: Session,
    name: String,
    pieces: List<BodyId>,
    depth: Int,
    edits: List<Feature>,
    open: Boolean,
    toggle: () -> Unit,
) {
    if (pieces.size == 1) return PieceRow(session, pieces.single(), depth, edits)
    val shown = session.view.shownBy(Selection.Bodies(pieces))
    val hidden = session.view.isHidden(shown)
    TreeRow(session, Selection.Bodies(pieces), PIECE_ROW) {
        RowLead(depth + 1) { FoldButton(open, toggle) }
        RowIcon(Icons.Outlined.Category, Included)
        RowText(name, Modifier.weight(1f), dim = hidden)
        RowEnd { Visibility(session, shown, hidden) }
    }
    if (open) pieces.forEach { PieceRow(session, it, depth + 1, edits) }
}

/** A derived volume, one piece of a split, and the features that act on it alone under it. */
@Composable
private fun PieceRow(session: Session, piece: BodyId, depth: Int, edits: List<Feature>) {
    val shown = session.view.shownBy(Selection.Body(piece))
    val hidden = session.view.isHidden(shown)
    TreeRow(session, Selection.Body(piece), PIECE_ROW) {
        RowLead(depth)
        RowIcon(Icons.Outlined.ViewInAr, Included)
        RowText(bodyName(session, piece.value), Modifier.weight(1f), dim = hidden)
        RowEnd { Visibility(session, shown, hidden) }
    }
    edits.filter { pieceOf(it) == piece }.forEach { VolumeRow(session, it, depth + 1) }
}

/**
 * The room before a row's icon, a step for each level it is in, the same whatever the row is or what is beside it, so no
 * row moves as the list changes; [fold], an element's fold button, stands in its last step.
 */
@Composable
private fun RowLead(depth: Int, fold: (@Composable () -> Unit)? = null) {
    Box(Modifier.width(STEP * depth), contentAlignment = Alignment.CenterEnd) { fold?.invoke() }
}

/** Folds or opens an element's row, in the room before its icon. */
@Composable
private fun FoldButton(open: Boolean, toggle: () -> Unit) {
    val chevron = if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight
    PanelButton(chevron, if (open) "Fold" else "Unfold", size = STEP, iconSize = FOLD_ICON, onClick = toggle)
}

/**
 * The room every row ends in, the same on every row whatever it holds (owner report 383): a button there, an eye or a
 * link, stands at the panel's edge in one column down the list, and a row with neither keeps the room empty.
 */
@Composable
private fun RowEnd(content: @Composable () -> Unit) {
    Box(Modifier.width(BUTTON).testTag(ROW_END), contentAlignment = Alignment.Center) { content() }
}

/** Selects the faces [faces] name, lit in the viewport and their rows lit, as a click on them there would. */
@Composable
private fun AttachedLink(session: Session, faces: List<FaceReference>) {
    PanelButton(Icons.Outlined.Link, "Show what it holds") {
        val names = faces.map { it.value }.toSet()
        val found = session.view.shown.faces.filter { key -> key.face.origins.any { it.value in names } }
        if (found.isNotEmpty()) session.view.select(Selection.Faces(found))
    }
}

/**
 * Shows or hides all [shown] holds together, as the hide key does: there on every row that can hold something to hide
 * from the moment the row is made, and only inert while it holds nothing yet, so no row's buttons move (report 261).
 */
@Composable
private fun Visibility(session: Session, shown: Showing, hidden: Boolean) {
    PanelButton(
        if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
        if (hidden) "Show" else "Hide",
        enabled = !shown.isEmpty(),
    ) { session.view.toggleHidden(shown) }
}

/**
 * A row standing for [stands]: lit while the pointer is on it, filled while it is selected, selecting it when clicked;
 * a second click soon after on the same row [opens] what it stands for, where that can be opened.
 */
@Composable
private fun TreeRow(
    session: Session,
    stands: Selection,
    tag: String,
    opens: (() -> Unit)? = null,
    // Whether the row can be carried to another, and the row it is as a place to carry rows to.
    carries: Boolean = false,
    takes: Into? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selected = stands in session.view.selection.rows
    val carry = LocalRowCarry.current
    val carried = carry?.carried == stands
    val target = takes != null && (carry?.over as? Drop.Inside)?.into == takes
    // What is picked on the model lives here: lit faintly, so the row says where (owner report 257).
    val holds = session.holdsPick(stands)
    DisposableEffect(carry, stands, takes) { onDispose { carry?.forget(stands, takes) } }
    DisposableEffect(stands) { onDispose { session.view.shownRows.gone(stands) } }
    // Where the pointer was pressed on the row, as the row stands, not as it is drawn while carried.
    var pressedAt by remember { mutableStateOf<Offset?>(null) }
    val doubleClick = LocalViewConfiguration.current.doubleTapTimeoutMillis
    // When the last press came, and whether it came soon enough after the one before to make a double click: timed by the
    // events themselves, so a first click that keeps the app busy for a while still pairs with the second.
    var lastPress by remember { mutableStateOf<Long?>(null) }
    var again by remember { mutableStateOf(false) }
    // A slow second click on the row already selected renames it in place, once no second click makes it a double.
    var wasSelected by remember { mutableStateOf(false) }
    var renameLater by remember { mutableStateOf<Job?>(null) }
    // Held at the press, Ctrl (Cmd on a Mac) adds the row to what is picked or takes it out, and Shift picks every row
    // drawn from the anchor to it, as in any file list (report 349).
    var toggling by remember { mutableStateOf(false) }
    var ranging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var origin by remember { mutableStateOf(Offset.Zero) }
    val menu = LocalRowMenu.current
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = ROW_HEIGHT)
            .testTag(tag)
            .zIndex(if (carried) 1f else 0f)
            // Where the row stands and what the pointer does on it are read before it is drawn where it is carried, so
            // they go by where it stands.
            .onGloballyPositioned {
                origin = it.positionInWindow()
                if (!carried) session.view.shownRows.at(stands, origin.y)
                if (takes != null && !carried) carry?.stands(takes, it.boundsInWindow())
                if (carries && !carried) carry?.row(stands, it.boundsInWindow())
            }
            .pointerInput(stands) {
                val deadZone = CARRY_DEAD_ZONE.toPx()
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> session.view.pointing = stands
                            PointerEventType.Exit -> if (session.view.pointing == stands) session.view.pointing = null
                            // The right button picks the row, keeping the rows picked with it, and opens the menu for
                            // them where the pointer is.
                            PointerEventType.Press -> if (event.buttons.isSecondaryPressed) {
                                if (stands !in session.view.selection.rows) session.view.select(stands)
                                event.changes.forEach { it.consume() }
                                menu(origin + event.changes.first().position)
                            } else {
                                val at = event.changes.first().uptimeMillis
                                again = lastPress?.let { at - it <= doubleClick } == true
                                toggling = event.keyboardModifiers.let { it.isCtrlPressed || it.isMetaPressed }
                                ranging = event.keyboardModifiers.isShiftPressed
                                lastPress = at
                                wasSelected = session.view.selection == stands
                                pressedAt = event.changes.first().position
                            }
                            // Pulled past the dead zone, the row is carried with the pointer; what it stands for goes
                            // where it is let go.
                            PointerEventType.Move -> pressedAt?.takeIf { carries && carry != null }?.let { from ->
                                val change = event.changes.first()
                                val pulled = change.position - from
                                if (carry?.carried != stands && pulled.getDistance() > deadZone) carry?.take(stands)
                                if (carry?.carried == stands) {
                                    change.consume()
                                    carry.pull(pulled, origin + change.position)
                                }
                            }
                            PointerEventType.Release -> {
                                pressedAt = null
                                if (carry?.carried == stands) {
                                    event.changes.forEach { it.consume() }
                                    carry.letGo()
                                }
                            }
                        }
                    }
                }
            }
            .graphicsLayer { translationY = if (carried) carry.by.y else 0f }
            // Lit under the pointer in the shape it is lit in when selected (owner report 236).
            .clip(MaterialTheme.shapes.small)
            .background(
                when {
                    target -> colors.primaryContainer
                    carried -> colors.surfaceContainerHighest
                    selected -> colors.secondaryContainer
                    holds -> colors.secondaryContainer.copy(alpha = HOLDS_PICK)
                    else -> Color.Transparent
                },
                MaterialTheme.shapes.small,
            )
            .pointerTarget()
            .clickable {
                renameLater?.cancel()
                val pickable = stands is Selection.Element || stands is Selection.Feature
                if (!(ranging && pickable)) session.view.shownRows.anchor = stands
                when {
                    ranging && pickable -> {
                        lastPress = null
                        session.pickRowsTo(stands, keeping = toggling)
                    }
                    toggling && pickable -> {
                        lastPress = null
                        session.view.select(toggledRow(session.view.selection, stands))
                    }
                    again && opens != null -> {
                        lastPress = null
                        opens()
                    }
                    wasSelected && !again && session.view.renaming == null -> renameLater = scope.launch {
                        delay(doubleClick)
                        session.view.renaming = stands
                    }
                    else -> session.view.select(stands)
                }
            }
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun RowIcon(icon: ImageVector, tint: Color, description: String? = null) =
    Icon(icon, description, Modifier.padding(horizontal = 6.dp).size(ROW_ICON), tint = tint)

/**
 * A row's [name], or, while [stands] is being renamed, a field holding it, all selected to type over: Enter or leaving
 * takes what is typed through [rename], Escape keeps the name.
 */
@Composable
private fun RowName(
    session: Session,
    stands: Selection,
    name: String,
    modifier: Modifier = Modifier,
    dim: Boolean = false,
    rename: (String) -> Unit,
) {
    if (session.view.renaming != stands) return RowText(name, modifier, dim)
    var value by remember { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    fun done(take: Boolean) {
        if (session.view.renaming != stands) return
        session.view.renaming = null
        value.text.trim().takeIf { take && it.isNotEmpty() && it != name }?.let(rename)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Gone with the name taken, the field gives the keyboard back to the window, so its keys keep working.
    val home = LocalHome.current
    val keys = Modifier.valueKeys(
        home,
        take = {
            done(take = true)
            home?.requestFocus()
        },
        putBack = { done(take = false) },
    )
    Field(
        value,
        { value = it },
        modifier.padding(end = 4.dp).focusRequester(focus).then(keys).testTag(ROW_RENAME).onFocusChanged { state ->
            if (focused && !state.isFocused) done(take = true)
            focused = state.isFocused
        },
    )
}

@Composable
private fun RowText(text: String, modifier: Modifier = Modifier, dim: Boolean = false) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
)

private val ROW_HEIGHT = 32.dp
private val ROW_ICON = 18.dp

// A level in the tree: what is inside an element stands this far right of it, its fold button in that room.
private val STEP = 22.dp
private val FOLD_ICON = 16.dp
private val PLACE_LINE = 2.dp

// How strongly a row is lit whose volume or element holds what is picked on the model.
private const val HOLDS_PICK = 0.4f

/** Marks the room each row of the elements panel ends in. */
const val ROW_END = "row-end"
