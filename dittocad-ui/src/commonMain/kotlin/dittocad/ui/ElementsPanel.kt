package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Architecture
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.isycat.compose.components.HoverTooltip
import com.isycat.compose.components.ScrollHintDefaults
import com.isycat.compose.components.inFrameOfItsOwn
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentLink
import dittocad.model.document.DraftFeature
import dittocad.model.document.Drawing
import dittocad.model.document.DrawingId
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PatternFeature
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.SweepFeature
import dittocad.model.document.sphere
import dittocad.model.evaluation.Derivation
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.FaceWay
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Member
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.OrderStep
import dittocad.model.evaluation.TargetChange
import dittocad.model.evaluation.levels
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.sourceOf
import dittocad.model.evaluation.word
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Marks the field a row's name is renamed in, in place. */
const val ROW_RENAME = "row-rename"

/** Marks where a carried row would go between others in the elements panel. */
const val ROW_PLACE = "row-place"

/** Marks why a carried row cannot go where the pointer is. */
const val ROW_HELD = "row-held"

/** Marks the elements panel's list of rows, which scrolls. */
const val ELEMENTS_LIST = "elements-list"

/** Marks each part's row in the elements panel, each element's, and each volume's. */
const val PART_ROW = "part-row"
const val ASSEMBLY_ROW = "assembly-row"

/** The tag of a locked element's lock mark on its row. */
const val LOCK_MARK = "lock-mark"

/** What a locked row's lock mark says. */
val LOCKED_TIP: String get() = Language.spoken.lockedUnlockItToChangeIt()
const val IMPORT_MARK = "import-mark"

/** What an imported part's mark says: where it came from, and where it is changed. */
fun importCaption(from: String) = Language.spoken.importedFromOpenItsDocumentTo(from)
const val ELEMENT_ROW = "element-row"
const val VOLUME_ROW = "volume-row"
const val PIECE_ROW = "piece-row"
const val HALF_ROW = "half-row"
const val HALF_LINKED = "half-linked"
const val HALF_UNLINKED = "half-unlinked"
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

/** [feature]'s name, where it is still the word it was given for what it was: the word for what it now is, [way]. */
internal fun shownName(feature: Feature, way: FaceWay?): String {
    val definition = feature.definition as? FaceMoveFeature ?: return feature.name
    return if (way != null && feature.name == definition.word) way.word else feature.name
}

/** What a feature does, in a word. */
fun kindOf(feature: Feature, way: FaceWay? = null): String = when (val definition = feature.definition) {
    // What it does to the bodies is its icon's to say, as an extrusion's is.
    is CodeFeature -> "code"
    is SketchFeature -> "sketch"
    is FaceMoveFeature -> way?.word ?: definition.word
    is BlendFeature -> definition.shape.word
    is RevolveFeature -> "revolve"
    is SweepFeature -> "sweep"
    is LoftFeature -> LOFT
    is PatternFeature -> "pattern"
    is MirrorFeature -> "mirror"
    is ShellFeature -> "shell"
    is DraftFeature -> "draft"
    is FaceDeleteFeature -> Language.spoken.deletedFaces()
    is FaceConstraintFeature -> definition.holds.word
    // A solid read from a file is a solid, as it is: where it came from is its history, not its kind (owner, 2026-11-12).
    // One made as a sphere is a solid too, still called a sphere (owner, 2026-11-16).
    is ImportedFeature -> if (definition.sphere != null) "sphere" else "solid"
    // A cut with a plane is a cut, as any is.
    is PlaneCutFeature -> "cut"
    is ConstructionFeature -> when (val datum = definition.datum) {
        is Datum.Plane -> "plane"
        is Datum.Line, is Datum.OnAxis, is Datum.FixedLine -> "line"
        is Datum.AtAngle -> if (datum.line) "line" else "plane"
        is Datum.ThroughPoints, is Datum.OnFace, is Datum.Fixed -> "plane"
        is Datum.Point, is Datum.Between, is Datum.Centroid -> "point"
        is Datum.Through -> if (datum.planar) "plane" else "line"
    }
    // An extrusion that cuts, adds or intersects is an extrusion all the same (regression case 215); its icon says which.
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
    SideEffect { PanelWork.seen("ElementsContent") }
    // Elements stand folded until opened; one something is carried into, or one holding what is picked, opens to show
    // it. Every other row that holds rows stands open until folded. Kept with the view, not the panel (report 586).
    val folds = session.view.folds
    val opened = folds.opened
    val folded = folds.folded
    val carry = remember(session) { RowCarry(session) { opened[it] = true } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    // Listed by value: a document made anew, as each step of a drag makes it, composes this list again only when what it
    // lists changed, and each row in view reads what it says for itself.
    // Searched, the rows found by name, each with the rows it stands in, every one open; the folds themselves stay as they are.
    val listed = remember(session) {
        derivedStateOf(structuralEqualityPolicy()) {
            val query = folds.search.orEmpty()
            if (query.isBlank()) session.listRows(opened, folded, folds.openedIn) else session.rowsFound(query)
        }
    }
    val rows = listed.value
    val list = folds.list
    // The room for fold arrows at the list's own level, only where a row there folds (see RowLead).
    val gutter = rows.any { it.depth == 0 && it.fold != null }
    // The arrow keys and a Shift-click go by the rows listed, in view or scrolled out of it.
    SideEffect { session.view.shownRows.list(rows.mapNotNull { it.stands }) }
    DisposableEffect(session) { onDispose { session.view.shownRows.list(emptyList()) } }
    // The row to rename, else the one picked last, is brought into view once, when it is picked or first listed: the
    // list then stays where it is scrolled to, whatever is folded or made above that row.
    val wanted = remember(session) {
        derivedStateOf { (session.view.renaming ?: session.view.selection.rows.lastOrNull())?.takeIf { it.hasRow } }
    }.value
    val faded = with(LocalDensity.current) { ScrollHintDefaults.FadeHeight.roundToPx() }
    // What is to be renamed, or was picked or made last, is shown: every element round it opens (regression case 450), and
    // round each other row picked with it, as the pieces Separate by element makes in elements of their own.
    LaunchedEffect(wanted) {
        val part = session.part
        (listOfNotNull(wanted) + session.view.selection.rows).distinct().forEach { row ->
            val around = when (row) {
                is Selection.Element -> part.elementsById[row.id]?.let { part.ancestors(row.id) }
                is Selection.Feature -> part.featureOrNull(row.id)?.element?.let { listOf(it) + part.ancestors(it) }
                else -> null
            }
            around?.forEach { opened[it] = true }
        }
    }
    LaunchedEffect(wanted) {
        if (wanted == null) return@LaunchedEffect
        val index = snapshotFlow { listed.value.indexOfFirst { it.stands == wanted } }.first { it >= 0 }
        // Scrolled in a frame of its own (Wabeco's ui-check, a sketch's line picked): see inFrameOfItsOwn.
        inFrameOfItsOwn()
        list.reveal(index, faded)
    }
    val rootInWindow = remember { RootInWindow() }
    CompositionLocalProvider(LocalRowCarry provides carry, LocalGutter provides gutter, LocalRootInWindow provides rootInWindow) {
        var tall by remember { mutableStateOf(0) }
        Column {
            folds.search?.let { query -> ElementsSearch(folds, query) }
            Box(
                Modifier.onGloballyPositioned {
                    origin = it.positionInWindow()
                    rootInWindow.offset = origin - it.positionInRoot()
                    tall = it.size.height
                },
            ) {
                // Only the rows in view are composed, laid out and drawn, however many the part has.
                HintedLazyColumn(Modifier.padding(horizontal = 6.dp).testTag(ELEMENTS_LIST), list, after = PANEL_FOOT) {
                    items(rows, key = { it.key }, contentType = { ((it as? ListRow.Proxied)?.shown ?: it)::class }) { listed ->
                        // Each row folds by one way, whatever it is (toggleFold): the row only says what it holds.
                        when (val row = (listed as? ListRow.Proxied)?.shown ?: listed) {
                            is ListRow.Proxied -> Unit
                            is ListRow.InPart -> OtherPartRow(session, row)
                            is ListRow.OfPart -> PartRow(session, row)
                            is ListRow.OfAssembly -> AssemblyRow(session, row)
                            is ListRow.OfDrawing -> DrawingRow(row.drawing) { openDrawing(row.drawing.id) }
                            is ListRow.OfElement -> ElementRow(session, row)
                            is ListRow.OfVolume -> {
                                VolumeRowOf(session, row)
                                // The sketch open lists what it is composed of under its own row, unless folded.
                                if (row.fold != false) SketchElementRows(session, row.id, leadOf(row.depth + 1, gutter))
                            }
                            is ListRow.OfPieces -> PiecesRow(session, row)
                            is ListRow.OfPiece -> PieceRow(session, row)
                            is ListRow.OfHalf -> HalfRow(session, row)
                        }
                    }
                }
                // Where a carried row would go between others; where what it builds on, or what builds on it, keeps it from
                // going, the line in the warning colour, and why under it: a drop refused is no failure (regression case 618).
                val held = carry.held
                val accent = if (held == null) MaterialTheme.colorScheme.primary else WarningColour
                carry.line?.let { (start, length) ->
                    Canvas(Modifier.matchParentSize().testTag(ROW_PLACE)) {
                        val at = start - origin
                        drawLine(accent, at, at + Offset(length, 0f), PLACE_LINE.toPx(), StrokeCap.Round)
                    }
                }
                carry.heldAt?.let { place ->
                    val at = place - origin
                    Text(
                        held.orEmpty(),
                        // Under the line, or over it where under would run past the foot of the list and be cut off.
                        Modifier.layout { measurable, constraints ->
                            val text = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                            val under = at.y.roundToInt()
                            val over = under - text.height - (PLACE_LINE * 2).roundToPx()
                            layout(text.width, text.height) {
                                text.place(at.x.roundToInt(), if (under + text.height > tall && over >= 0) over else under)
                            }
                        }
                            .background(WarningContainer, MaterialTheme.shapes.small)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag(ROW_HELD),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

/** Whether a row of the elements panel may stand for this: a part, an element, a volume, or pieces of a split. */
private val Selection.hasRow: Boolean
    get() = this is Selection.Part || this is Selection.Assembly || this is Selection.Element || this is Selection.Feature ||
        this is Selection.Body ||
        this is Selection.Bodies

/**
 * Scrolls as little as shows the row at [index] whole and clear of the list's ends, which fade over [faded] while more
 * is past them: to the top where it stood above, to the foot where below.
 */
private suspend fun LazyListState.reveal(index: Int, faded: Int) {
    val below = index > firstVisibleItemIndex
    val jumped = layoutInfo.visibleItemsInfo.none { it.index == index }
    if (jumped) scrollToItem(index)
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val above = item.offset - info.viewportStartOffset - faded
    val past = item.offset + item.size - info.viewportEndOffset + faded
    when {
        above < 0 -> scrollBy(above.toFloat())
        past > 0 || (jumped && below) -> scrollBy(past.toFloat())
    }
}

@Composable
private fun DrawingRow(drawing: Drawing, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT).clip(MaterialTheme.shapes.small).clickable(onClick = open)
            .testTag("$DRAWING_ROW:${drawing.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowLead(0, null) {}
        RowIcon(Icons.Outlined.Architecture, MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            drawing.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        PanelButton(Icons.Outlined.Edit, Language.spoken.open2(), onClick = open)
    }
}

@Composable
private fun PartRow(session: Session, row: ListRow.OfPart) {
    val toggle = { session.toggleFold(row) }
    SideEffect { PanelWork.seen("PartRow") }
    val (id, name, editing) = row
    // Read by value, so that the part made anew, as each step of a drag makes it, composes the row again only where what
    // it shows changed.
    val (shown, hidden) = remember(session, id) {
        derivedStateOf(structuralEqualityPolicy()) { session.view.shownBy(Selection.Part(id)).let { it to session.view.isHidden(it) } }
    }.value
    val colors = MaterialTheme.colorScheme
    val opens = { session.view.enterPart(id) }
    // Imported from a file that could not be read, it shows failed as a feature that failed does, the inspector saying why.
    val unread = row.imported?.let { LocalPartFiles.current?.unreadable?.get(it.file) }
    TreeRow(
        session,
        row,
        PART_ROW,
        if (unread != null) Icons.Outlined.ErrorOutline else Icons.Outlined.ViewInAr,
        when {
            unread != null -> colors.error
            editing -> colors.primary
            else -> colors.onSurfaceVariant
        },
        toggle,
        opens = opens,
        takes = if (editing) Into(null) else Into(null, part = id),
    ) {
        RowName(session, Selection.Part(id), name, Modifier.weight(1f), dim = hidden) { session.renamePart(id, it) }
        // An instance is a part as its source is, marked only as linked to it.
        row.source?.let { source -> LinkMark(instanceCaption(source)) }
        // Imported from another document, which alone changes it (report 516): marked so, its document a click away.
        val openFile = LocalOpenFile.current
        row.imported?.let { from ->
            val caption = unread?.let { "$IMPORT_NOT_REFRESHED ${from.name}: $it" } ?: importCaption(from.name)
            PanelButton(Icons.AutoMirrored.Outlined.OpenInNew, caption, modifier = Modifier.testTag(IMPORT_MARK)) {
                openFile(from.file)
            }
        }
        val locked = remember(session, id) { derivedStateOf { session.document.partsById[id]?.locked == true } }.value
        LockMark(locked)
        if (!editing && row.imported == null) PanelButton(Icons.Outlined.Edit, Language.spoken.edit()) { session.view.enterPart(id) }
        RowEnd { Visibility(session, shown, hidden) }
    }
}

/**
 * An assembly's row: it folds what it holds, parts and assemblies, listed under it; it is picked as a whole, with every
 * part in it, and an instance of another is marked as linked to it.
 */
@Composable
private fun AssemblyRow(session: Session, row: ListRow.OfAssembly) {
    val toggle = { session.toggleFold(row) }
    SideEffect { PanelWork.seen("AssemblyRow") }
    val stands = Selection.Assembly(row.id)
    val (shown, hidden) = remember(session, row.id) {
        derivedStateOf(structuralEqualityPolicy()) { session.view.shownBy(stands).let { it to session.view.isHidden(it) } }
    }.value
    val colors = MaterialTheme.colorScheme
    // Opened as a part is, by a double click or its Edit button (regression case 580).
    val opens = { session.view.enterAssembly(row.id) }
    TreeRow(
        session,
        row,
        ASSEMBLY_ROW,
        Icons.Outlined.Widgets,
        if (row.editing) colors.primary else colors.onSurfaceVariant,
        toggle,
        opens = opens,
        takes = Into(null, members = AssemblyLevel(row.id)),
    ) {
        RowName(session, stands, row.name, Modifier.weight(1f), dim = hidden) { session.renameAssembly(row.id, it) }
        row.source?.let { source -> LinkMark(instanceCaption(source)) }
        if (!row.editing) PanelButton(Icons.Outlined.Edit, Language.spoken.edit(), onClick = opens)
        RowEnd { Visibility(session, shown, hidden) }
    }
}

/** The mark of a row standing for a linked instance, saying what it is an instance of. */
@Composable
private fun LinkMark(caption: String) = HoverTooltip(tooltip = { Tip(caption) }) {
    RowIcon(Icons.Outlined.Link, MaterialTheme.colorScheme.onSurfaceVariant, caption)
}

/**
 * A row of the elements panel as it is listed, top to bottom, whether in view or not; compared by value. Every row is
 * laid out, picked, carried, folded and named the same way, whatever it stands for ([TreeRow]): what it is gives only
 * its icon, its name and what it offers.
 */
internal sealed interface ListRow {
    /** What tells the row from every other listed, whatever else of it changes. */
    val key: String

    /** What the row stands for, where the arrow keys step to it and a Shift-click's range takes it in. */
    val stands: Selection?

    /** How many levels in it stands: rows of one level stand alike, each level a step further in than the one it is in. */
    val depth: Int

    /** Whether it holds rows and they are shown: null where it holds none, so it has no fold arrow. */
    val fold: Boolean?

    /** The row as it is where it holds rows, shown ([open]) or folded; listed so where its rows are listed with it. */
    fun folding(open: Boolean): ListRow = this

    /** A part's row, [depth] assemblies in; [source] names what it is a linked instance of. */
    data class OfPart(
        val id: PartId,
        val name: String,
        val editing: Boolean,
        override val depth: Int = 0,
        val source: String? = null,
        val imported: DocumentLink? = null,
        // A part holds what makes it, always: it folds, and opening one not being edited opens it for editing.
        override val fold: Boolean = false,
    ) : ListRow {
        override val key = "part:${id.value}"
        override val stands get() = Selection.Part(id)
    }

    /**
     * An assembly's row, [depth] assemblies in, its parts and assemblies shown or folded as [fold] says; [editing] where
     * its edit context is open.
     */
    data class OfAssembly(
        val id: AssemblyId,
        val name: String,
        override val depth: Int,
        override val fold: Boolean,
        val source: String?,
        val editing: Boolean = false,
    ) : ListRow {
        override val key = "assembly:${id.value}"
        override val stands get() = Selection.Assembly(id)
    }

    data class OfDrawing(val drawing: Drawing) : ListRow {
        override val key = "drawing:${drawing.id}"
        override val stands: Selection? get() = null
        override val depth get() = 0
        override val fold: Boolean? get() = null
    }

    /**
     * A row of what instance [via] stands for, its source's own, listed under the instance as under the source: it stands
     * for the source's, as an edit of the instance is made on the source.
     */
    data class Proxied(val row: ListRow, val via: ElementId) : ListRow {
        override val key = "via:${via.value}:${row.key}"
        override val stands get() = row.stands
        override val depth get() = row.depth
        override val fold get() = row.fold

        override fun folding(open: Boolean) = copy(row = row.folding(open))

        /** The row it shows, through proxies of proxies. */
        val shown: ListRow get() = generateSequence(row) { (it as? Proxied)?.row }.last()
    }

    /**
     * A row of part [part], not the one being edited, listed under its part's row as the part's own are while it is
     * edited: shown as it is, and picked by opening the part. What it stands for is that part's, so here it stands for
     * nothing.
     */
    data class InPart(val row: ListRow, val part: PartId) : ListRow {
        override val key = "in:${part.value}:${row.key}"
        override val stands: Selection? get() = null
        override val depth get() = row.depth
        override val fold get() = row.fold

        override fun folding(open: Boolean) = copy(row = row.folding(open))
    }

    data class OfElement(val element: Element, override val depth: Int, override val fold: Boolean?) : ListRow {
        override val key = "element:${element.id.value}"
        override val stands get() = Selection.Element(element.id)
    }

    /** A volume's row, a sketch's among them, [depth] steps in; [lines], the sketch open, lists what it is drawn of. */
    data class OfVolume(val id: FeatureId, override val depth: Int, val lines: Boolean = false, override val fold: Boolean? = null) :
        ListRow {
        override val key = "volume:${id.value}"
        override val stands get() = Selection.Feature(id)

        override fun folding(open: Boolean) = copy(fold = open)
    }

    /** The [pieces] one side of a split left, several of them, in a row named [name] that folds them; [side] tells it. */
    data class OfPieces(
        val name: String,
        val pieces: List<BodyId>,
        override val depth: Int,
        val side: String,
        override val fold: Boolean? = null,
    ) : ListRow {
        override val key = "pieces:$side"
        override val stands get() = Selection.Bodies(pieces)

        override fun folding(open: Boolean) = copy(fold = open)
    }

    /**
     * A half of blend [blend] that a cut divided, named [name], the half wall [at] of the cut bounds: picked, its faces
     * are, which [stands] holds; [linked] while it takes the blend's size.
     */
    data class OfHalf(
        val blend: FeatureId,
        val at: FaceReference,
        val name: String,
        val linked: Boolean,
        override val stands: Selection.Faces,
        override val depth: Int,
    ) : ListRow {
        override val key = "half:${blend.value}:${at.value}"
        override val fold: Boolean? get() = null
    }

    /** A derived volume, one piece of a split, named [name]. */
    data class OfPiece(val piece: BodyId, val name: String, override val depth: Int, override val fold: Boolean? = null) : ListRow {
        override val key = "piece:${piece.value}"
        override val stands get() = Selection.Body(piece)

        override fun folding(open: Boolean) = copy(fold = open)
    }
}

/**
 * [rows] with every row that holds the rows listed after it, deeper in, given its fold arrow, and the rows of each one
 * [folded] left out: one rule for every row whose rows are listed with it. A row whose rows are listed only while it is
 * open, a part, an assembly or an element, says for itself whether it folds.
 */
private fun folding(rows: List<ListRow>, folded: Map<String, Boolean>): List<ListRow> {
    val out = ArrayList<ListRow>(rows.size)
    var under = Int.MAX_VALUE
    rows.forEachIndexed { index, row ->
        if (row.depth > under) return@forEachIndexed
        under = Int.MAX_VALUE
        val next = rows.getOrNull(index + 1)?.depth ?: -1
        val holds = row.fold == null && (row.holdsLines || next > row.depth)
        val open = folded[row.shownKey] != true
        out += if (holds) row.folding(open) else row
        if (row.fold == false || (holds && !open)) under = row.depth
    }
    return out
}

/** The key of the row [this] shows, through proxies: an instance's rows fold as its source's do. */
private val ListRow.shownKey: String get() = ((this as? ListRow.Proxied)?.shown ?: this).key

/** Whether [this] is the sketch open, listing what it is drawn of under it. */
private val ListRow.holdsLines: Boolean get() = (((this as? ListRow.Proxied)?.shown ?: this) as? ListRow.OfVolume)?.lines == true

/**
 * Folds [row] where it is open, opens it where folded, and does nothing else: what is edited and picked, the tool open
 * and the camera stay as they were, whatever the row (report 656). A part not being edited, and each element in it,
 * opens by [TreeFolds.openedIn]: its rows are listed read only until the part is opened for editing.
 */
private fun Session.toggleFold(row: ListRow) {
    val folds = view.folds
    val open = row.fold == true
    when {
        row is ListRow.InPart && row.row is ListRow.OfElement -> folds.openedIn[row.key] = !open
        row is ListRow.OfElement -> folds.opened[row.element.id] = !open
        row is ListRow.OfPart && !row.editing -> folds.openedIn[row.key] = !open
        else -> folds.folded[row.key] = open
    }
}

/**
 * Opens ([open]) or folds the rows of the elements panel that hold rows: those [picked], or every row, the rows each
 * lists opening in turn, however deep; nothing else changes. Where not [apply]ing, only says whether any would change.
 */
internal fun Session.foldRows(open: Boolean, picked: Boolean, apply: Boolean = true): Boolean {
    val folds = view.folds
    var changed = false
    repeat(if (picked) 1 else DEEPEST) {
        val rows = listRows(folds.opened, folds.folded, folds.openedIn).filter { row ->
            row.fold == !open && (!picked || row.stands?.let { view.selection.items.contains(it) } == true)
        }
        if (rows.isEmpty() || !apply) return changed || rows.isNotEmpty()
        rows.forEach(::toggleFold)
        changed = true
    }
    return changed
}

// How many levels in opening every row goes at most: far deeper than any model nests.
private const val DEEPEST = 64

/** Which rows of the elements panel are folded or open, and where it is scrolled: the view's, not the panel's (report 586). */
class TreeFolds {
    /** The elements opened, which stand folded until opened. */
    val opened = mutableStateMapOf<ElementId, Boolean>()

    /** Every other row folded, by its key, which stands open until folded. */
    val folded = mutableStateMapOf<String, Boolean>()

    /** Parts not being edited opened, and elements opened in them, by their rows' keys: they stand folded until opened. */
    val openedIn = mutableStateMapOf<String, Boolean>()

    /** Where the list is scrolled to. */
    val list = LazyListState()

    /** What the rows are searched for, while the search box stands over them; null while it is put away. */
    var search: String? by mutableStateOf(null)

    /** How many times the search was asked for: each time, its box takes the keyboard. */
    var searchAsked by mutableStateOf(0)
        private set

    /** Opens the search over the rows, as it is, its box taking the keyboard. */
    fun searchElements() {
        if (search == null) search = ""
        searchAsked++
    }
}

/**
 * Every row the elements panel lists, top first: each part, under the one being edited the level of it open with every
 * element [opened] in it, a cutting plane's pieces after it, those [folded] left out, then the drawings.
 */
internal fun Session.listRows(
    opened: Map<ElementId, Boolean>,
    folded: Map<String, Boolean>,
    openedIn: Map<String, Boolean>,
): List<ListRow> {
    PanelWork.seen(LISTED)
    val listing = listing()
    // The whole part, as it is outside any edit context: the element whose context is open, and those it is in, stand
    // open, and the rows outside it are dimmed; entering changes nothing of how the tree stands (regression case 697).
    val context = listing.scope?.let { setOf(it) + part.ancestors(it) }.orEmpty()
    val isOpen = { element: ElementId -> opened[element] == true || element in context }
    val edited = partLevel(part, evaluation, isOpen, Listed(::listed, rowsInside()), lines = ::listsLines, halves = ::halfRows)
    // A part not being edited lists its rows as they are, in its own order, read only.
    val other = { id: PartId, depth: Int ->
        val source = document.sourceOf(id)
        val evaluation = resultOf(source).evaluation
        document.partsById[source]?.let { part ->
            val opens = { element: ElementId -> openedIn["in:${id.value}:element:${element.value}"] == true }
            // Where its rows lie inside others, found once for this listing of it.
            val inside = RowsInside.of(part, document.snapLinks)
            val listed = { scope: ElementId? -> part.listedAt(scope, evaluation, inside, listings.freeFirst) }
            partLevel(part, evaluation, opens, Listed(listed, inside), lines = { false })(null, depth).map { ListRow.InPart(it, id) }
        }.orEmpty()
    }
    val parts = { member: ListedPart, depth: Int ->
        if (member.id ==
            listing.editing
        ) {
            edited(null, depth)
        } else {
            other(member.id, depth)
        }
    }
    // A part not edited lists its rows from its result: listed as before while it is the same.
    val listedFrom = { member: ListedPart -> resultOf(document.sourceOf(member.id)) }
    val levels = assemblyLevel(listing, Folds(folded, openedIn), parts, listedFrom)
    val rows = if (listing.drawings.isEmpty()) levels else levels + listing.drawings.map(ListRow::OfDrawing)
    return folding(rows, folded)
}

/** A part's rows as the list shows them: each level's [rows] in order, and which lie [inside] others. */
private class Listed(val rows: (ElementId?) -> List<Selection>, val inside: RowsInside)

/**
 * The rows of [part], as [evaluation] found it, a level from its scope at a depth: each element, open where [isOpen]
 * says, with what it holds under it, and each volume with a cutting plane's pieces after it. [listed] gives a level's
 * rows in order and which lie inside others, and [lines] whether a sketch lists what it is drawn of under it.
 */
private fun partLevel(
    part: Part,
    evaluation: Evaluation,
    isOpen: (ElementId) -> Boolean,
    listed: Listed,
    lines: (FeatureId) -> Boolean,
    // The rows of the halves a cut divided a blend into, under its row, at a depth.
    halves: (FeatureId, Int) -> List<ListRow> = { _, _ -> emptyList() },
): (ElementId?, Int) -> List<ListRow> {
    val pieces = evaluation.derived.entries.groupBy { it.value.by }
    // Which elements hold anything, so only those fold.
    val holding = part.features.mapNotNullTo(HashSet()) { it.element } + part.elements.mapNotNull { it.parent }
    fun level(scope: ElementId?, depth: Int): List<ListRow> =
        scopeRowsOf(part, evaluation, listed.inside, listed.rows(scope), scope).flatMap { row ->
            when (row) {
                is ScopeRow.Element -> isOpen(row.element.id).let { open ->
                    // An instance lists all its source holds, however deep, as the source does.
                    val source = row.element.link?.source?.takeIf { it in part.elementsById && row.element.id !in part.within(it) }
                    val holds = (source ?: row.element.id) in holding
                    listOf(ListRow.OfElement(row.element, depth, open.takeIf { holds })) + when {
                        !open || !holds -> emptyList()
                        source != null -> level(source, depth + 1).map { ListRow.Proxied(it, row.element.id) }
                        else -> level(row.element.id, depth + 1)
                    }
                }
                // A cutting plane's pieces fork after it: they stand under it, and can never be listed before it.
                is ScopeRow.Volume ->
                    listOf(ListRow.OfVolume(row.id, depth + row.inset, lines(row.id))) + halves(row.id, depth + row.inset + 1) +
                        piecesOf(PartAt(part, evaluation), pieces[row.id].orEmpty(), row.id, depth + row.inset + 1, row.pieceEdits)
            }
        }
    return ::level
}

/**
 * The rows of the halves a cut divided blend [id] into, [depth] deep, each named after the blend and counted from 1
 * (owner, 2026-11-19: the blend forks at the cut, never split).
 */
private fun Session.halfRows(id: FeatureId, depth: Int): List<ListRow> {
    if (part.featureOrNull(id)?.definition !is BlendFeature) return emptyList()
    val name = part.feature(id).name
    return blendHalvesOf(id).mapIndexed { index, half ->
        ListRow.OfHalf(id, half.at, "$name.${index + 1}", half.linked, facesOf(half), depth)
    }
}

/** Whether [id] is the sketch open and holds something to list under it. */
private fun Session.listsLines(id: FeatureId): Boolean =
    id == view.sketch.feature && sketchOf(this, id)?.let { it.curves.isNotEmpty() || it.constraints.isNotEmpty() } == true

/**
 * The rows of the pieces cutting plane [plane] left, [pieces], each a derived volume of its own; a side that came apart
 * into several holds them in a row of its own; the features of [edits] that act on one piece alone stand under it.
 */
private fun piecesOf(
    at: PartAt,
    pieces: List<Map.Entry<BodyId, Derivation>>,
    plane: FeatureId,
    depth: Int,
    edits: List<Feature>,
): List<ListRow> {
    // A piece is a volume, never a tool's: named as the model names volumes.
    val bodyName = { body: String -> Names.ofBody(at.part, BodyId(body), at.evaluation.derived, at.evaluation) }
    fun pieceRows(piece: BodyId, at: Int): List<ListRow> = listOf(ListRow.OfPiece(piece, bodyName(piece.value), at)) +
        edits.filter { pieceOf(it) == piece }.map { ListRow.OfVolume(it.id, at + 1) }
    return pieces.groupBy { (id, derivation) -> derivation.side?.let { derivation.from to it } ?: id }
        .flatMap { (side, members) ->
            val bodies = members.map { it.key }
            val (first, derivation) = members.first()
            val name = derivation.side?.let { "${bodyName(derivation.from.value)} ${it.word}" } ?: bodyName(first.value)
            when (bodies.size) {
                1 -> pieceRows(bodies.single(), depth)
                else -> listOf(ListRow.OfPieces(name, bodies, depth, "${plane.value}:$side")) + bodies.flatMap { pieceRows(it, depth + 1) }
            }
        }
}

/**
 * The rows of the document's levels: its parts, the one being edited open by [folds], then its assemblies, each holding
 * a level, those folded left closed. Where only the part being edited can have changed, as at each step of a drag, the
 * rows of every other part and assembly are those listed last, and only the edited part's are listed anew: however many
 * parts the document has. [listedFrom] says what a part not being edited lists its rows from.
 */
private fun assemblyLevel(
    listing: Listing,
    folds: Folds,
    // A part's rows, [depth] deep: the one edited's, or another's, read only.
    partLevel: (ListedPart, Int) -> List<ListRow>,
    listedFrom: (ListedPart) -> Any,
): List<ListRow> {
    val folded = folds.folded.toMap()
    val openedIn = folds.openedIn.toMap()
    levelsListed?.takeIf { was ->
        was.listing == listing && was.folded == folded && was.openedIn == openedIn &&
            was.othersOpen.all { (member, from) -> listedFrom(member) === from }
    }?.let { was -> return was.withEdited(partLevel) }
    val asked = LevelAsked(listing, folds, partLevel, partRowsMade, HashMap(), listedFrom)
    val rows = ArrayList<ListRow>().also { assemblyLevelInto(it, asked, null, 0) }
    partRowsMade = asked.made
    levelsListed = LevelsListed(listing, folded, openedIn, asked.othersOpen, rows, asked.edited)
    return rows
}

/** What every level of [assemblyLevel] is listed with, the part rows listed last and now, and what was found listing them. */
private class LevelAsked(
    val listing: Listing,
    val folds: Folds,
    val partLevel: (ListedPart, Int) -> List<ListRow>,
    val before: Map<ListedPart, ListRow.OfPart>,
    val made: MutableMap<ListedPart, ListRow.OfPart>,
    val listedFrom: (ListedPart) -> Any,
) {
    /** Each part listed open but not edited, with what its rows were listed from. */
    val othersOpen = ArrayList<Pair<ListedPart, Any>>()

    /** Where the edited part's own rows stand, listed open: the part, its rows' depth, the first's place and how many. */
    var edited: EditedRows? = null
}

/** Where the rows of [part], the part being edited, stand among a listing's: [count] of them from [first], [depth] deep. */
private class EditedRows(val part: ListedPart, val depth: Int, val first: Int, val count: Int)

/**
 * The document's levels as last listed, from [listing] with rows [folded] and parts [openedIn], each part open but not
 * edited from what [othersOpen] says: the same listing again lists the same rows, only the edited part's anew.
 */
private class LevelsListed(
    val listing: Listing,
    val folded: Map<String, Boolean>,
    val openedIn: Map<String, Boolean>,
    val othersOpen: List<Pair<ListedPart, Any>>,
    private val rows: List<ListRow>,
    private val edited: EditedRows?,
) {
    /** The rows listed, the edited part's listed anew by [partLevel]. */
    fun withEdited(partLevel: (ListedPart, Int) -> List<ListRow>): List<ListRow> {
        val at = edited ?: return rows
        val own = partLevel(at.part, at.depth)
        return ArrayList<ListRow>(rows.size - at.count + own.size).apply {
            addAll(rows.subList(0, at.first))
            addAll(own)
            addAll(rows.subList(at.first + at.count, rows.size))
        }
    }
}

// Each part's row as last listed: a part listed as it was is listed by the same row, its key made once, not once an
// edit (the RC buggy's 642, each step of a drag, 2026-11-20). Read and written on the window's thread alone.
private var partRowsMade: Map<ListedPart, ListRow.OfPart> = emptyMap()

// The document's levels as last listed. Read and written on the window's thread alone.
private var levelsListed: LevelsListed? = null

private fun assemblyLevelInto(rows: MutableList<ListRow>, asked: LevelAsked, at: AssemblyId?, depth: Int) {
    val (listing, folds) = asked.listing to asked.folds
    for (member in listing.members[at].orEmpty()) {
        when (member) {
            is ListedPart -> partRowsInto(rows, asked, member, depth)
            is ListedAssembly -> {
                val open = folds.folded["assembly:${member.id.value}"] != true
                rows.add(
                    ListRow.OfAssembly(
                        member.id,
                        member.name,
                        depth,
                        open,
                        member.source,
                        member.id == listing.assembly && listing.editing == null,
                    ),
                )
                if (open) assemblyLevelInto(rows, asked, member.id, depth + 1)
            }
        }
    }
}

/** The row of [member], a part, [depth] deep, and where it is open the rows of what it holds after it. */
private fun partRowsInto(rows: MutableList<ListRow>, asked: LevelAsked, member: ListedPart, depth: Int) {
    val editing = member.id == asked.listing.editing
    val was = asked.before[member]
    val key = was?.key ?: "part:${member.id.value}"
    // The part edited stands open until folded; every other folded until opened, its rows then read only.
    val open = if (editing) asked.folds.folded[key] != true else asked.folds.openedIn[key] == true
    val row = was?.takeIf { it.editing == editing && it.depth == depth && it.fold == open }
        ?: ListRow.OfPart(member.id, member.name, editing, depth, member.source, member.imported, open)
    asked.made[member] = row
    rows.add(row)
    if (!open) return
    val first = rows.size
    if (!editing) asked.othersOpen += member to asked.listedFrom(member)
    rows.addAll(asked.partLevel(member, depth + 1))
    if (editing) asked.edited = EditedRows(member, depth + 1, first, rows.size - first)
}

/** A part or an assembly as the elements panel lists it, in assembly [at] or at the document's own level. */
private sealed interface ListedMember {
    val at: AssemblyId?
}

/** A part as the elements panel lists it: in [at], and a linked instance of the part named [source]. */
private data class ListedPart(
    val id: PartId,
    val name: String,
    override val at: AssemblyId?,
    val source: String?,
    val imported: DocumentLink? = null,
) : ListedMember

/** An assembly as the elements panel lists it: in [at], and a linked instance of the assembly named [source]. */
private data class ListedAssembly(val id: AssemblyId, val name: String, override val at: AssemblyId?, val source: String?) : ListedMember

/**
 * The parts, assemblies and drawings the elements panel lists, the part being edited and the level of it open; compared
 * by value.
 */
private data class Listing(
    // What each level lists, in its order, parts and assemblies together.
    val members: Map<AssemblyId?, List<ListedMember>>,
    val editing: PartId?,
    // The assembly whose edit context is open, or holds the part being edited.
    val assembly: AssemblyId?,
    val scope: ElementId?,
    val drawings: List<Drawing>,
    // Whether rows free of dependencies are listed first, in the parts not being edited as in the one that is.
    val freeFirst: Boolean,
)

private fun Session.listing(): Listing = Listing(
    listedMembers(document),
    active.takeIf { view.inPart },
    view.assembly,
    view.editing,
    document.drawings,
    listings.freeFirst,
)

// The members last listed, and the parts and assemblies they were listed from: an edit that changes no part's name,
// place, level, link or source, as each step of a drag does not, lists them as they were (the RC buggy's 642 listed
// anew at each step of a chamfer's drag, 2026-11-19).
private var membersListed: Triple<List<Part>, List<Assembly>, Map<AssemblyId?, List<ListedMember>>>? = null

private fun listedMembers(document: Document): Map<AssemblyId?, List<ListedMember>> {
    membersListed?.let { (parts, assemblies, members) ->
        if (assemblies == document.assemblies && parts.size == document.parts.size &&
            parts.indices.all { listedAlike(parts[it], document.parts[it]) }
        ) {
            return members.also { membersListed = Triple(document.parts, document.assemblies, it) }
        }
    }
    return membersOf(document).also { membersListed = Triple(document.parts, document.assemblies, it) }
}

/** Whether [was] and [now] are listed alike: the same name, level, place, link and source. */
private fun listedAlike(was: Part, now: Part): Boolean = was === now || (
    was.id == now.id && was.name == now.name && was.assembly == now.assembly && was.place == now.place &&
        was.link == now.link && was.from == now.from
    )

private fun membersOf(document: Document): Map<AssemblyId?, List<ListedMember>> {
    val partNames = document.parts.associate { it.id to it.name }
    val assemblyNames = document.assemblies.associate { it.id to it.name }
    val parts = document.parts.associateBy { it.id }
    val assemblies = document.assemblies.associateBy { it.id }
    return document.levels().mapValues { (_, level) ->
        level.map { member ->
            when (member) {
                is Member.OfPart -> parts.getValue(member.id).let {
                    ListedPart(it.id, it.name, it.assembly, it.link?.let { link -> partNames[link.source] }, it.from)
                }
                is Member.OfAssembly -> assemblies.getValue(member.id).let {
                    ListedAssembly(it.id, it.name, it.parent, it.link?.let { link -> assemblyNames[link.source] })
                }
            }
        }
    }
}

/** Rows folded, by key, which stand open until folded, and those of parts not edited opened, which stand folded until opened. */
private class Folds(val folded: Map<String, Boolean>, val openedIn: Map<String, Boolean>)

/** A part, as [evaluation] found it: what a level of rows is listed from, the part edited or another. */
private class PartAt(val part: Part, val evaluation: Evaluation)

/** A row a level of the elements panel lists, compared by value. */
private sealed interface ScopeRow {
    data class Element(val element: dittocad.model.document.Element) : ScopeRow

    /**
     * A row of a feature, with the edits of single pieces its pieces carry under them, [inset] steps further in than the
     * level for each row it lies inside, as a sketch in a sketch.
     */
    data class Volume(val id: FeatureId, val pieceEdits: List<Feature>, val inset: Int = 0) : ScopeRow
}

/** The rows level [scope] of [part] lists, in order, [listed] being them in the order the list shows them. */
private fun scopeRowsOf(
    part: Part,
    evaluation: Evaluation,
    inside: RowsInside,
    listed: List<Selection>,
    scope: ElementId?,
): List<ScopeRow> {
    // In the order the list shows them, a row lying inside another, as a sketch in a sketch or a plane made through a
    // sketch's points, right after it a step further in.
    val listedIds = listed.mapNotNullTo(HashSet()) { (it as? Selection.Feature)?.id }
    // Looked up by id, never by scanning: a part of thousands of volumes lists them on every edit, as each frame of a drag.
    val parentOf = { id: FeatureId -> inside[id]?.takeIf(listedIds::contains) }
    val levelOf = { id: FeatureId -> generateSequence(parentOf(id), parentOf).count() }
    // An edit of one piece of a split stands under that piece, on its branch of the fork, not among the rest.
    val pieceEdits = part.features.filter { it.element == scope && pieceOf(it) in evaluation.derived }
    val pieceEditIds = pieceEdits.mapTo(HashSet()) { it.id }
    // An edit of a volume's own faces, a face moved, drafted, deleted or held, has its row like any feature (report 659).
    return listed.filterNot { item ->
        item is Selection.Feature && item.id in pieceEditIds
    }.mapNotNull { item ->
        when (item) {
            is Selection.Element -> part.elementsById[item.id]?.let(ScopeRow::Element)
            is Selection.Feature -> part.featureOrNull(item.id)?.let { feature ->
                ScopeRow.Volume(feature.id, pieceEdits, levelOf(feature.id))
            }
            else -> null
        }
    }
}

@Composable
private fun ElementRow(session: Session, row: ListRow.OfElement) {
    val toggle = { session.toggleFold(row) }
    SideEffect { PanelWork.seen("ElementRow") }
    val element = row.element
    val open = row.fold == true
    val relation = relationOf(session, Selection.Element(element.id)).value
    // All the row says of the element, read by value: a part made anew, as each step of a drag, composes the row again
    // only where what it says changed.
    val state = remember(session, element.id) { derivedStateOf(structuralEqualityPolicy()) { session.elementRowState(element.id) } }.value
    val (shown, hidden, empty, problem) = state
    // What failed inside it shows on its row, and says why while the row that failed is folded away.
    TreeRow(
        session,
        row,
        ELEMENT_ROW,
        if (problem == null) Icons.Outlined.Category else Icons.Outlined.ErrorOutline,
        if (problem == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        toggle,
        failed = problem,
        opens = { session.view.enter(element.id) },
        takes = Into(element.id),
        relation = relation,
    ) {
        Column(Modifier.weight(1f)) {
            RowName(session, Selection.Element(element.id), element.name, dim = hidden || empty || state.outside) {
                session.renameElement(element.id, it)
            }
            problem?.takeIf { !open }?.let { RowNote(it) }
        }
        // An instance is an element as its source is, marked only as linked to it.
        state.source?.let { source ->
            HoverTooltip(tooltip = { Tip(instanceCaption(source)) }) {
                RowIcon(Icons.Outlined.Link, MaterialTheme.colorScheme.onSurfaceVariant, instanceCaption(source))
            }
        }
        LockMark(state.locked)
        PanelButton(Icons.Outlined.Edit, Language.spoken.edit()) { session.view.enter(element.id) }
        RowEnd { Visibility(session, shown, hidden) }
    }
}

/**
 * What an element's row says of it: what it shows and whether that is hidden, whether it holds nothing, and its problem.
 * Where a priority placed it is said by where the row stands, never in words the user can do nothing with.
 */
private data class ElementRowState(
    val shown: Showing,
    val hidden: Boolean,
    val empty: Boolean,
    val problem: String?,
    val source: String? = null,
    val locked: Boolean = false,
    val outside: Boolean = false,
)

private fun Session.elementRowState(id: ElementId): ElementRowState {
    val shown = view.shownBy(Selection.Element(id))
    // An element with nothing in it has no effect, and says so as a suppressed volume does; an instance holds what its source does.
    val holder = part.sourceOf(id)
    val empty = part.within(holder).let { inside -> part.features.none { it.element in inside } }
    val source = holder.takeIf { it != id }?.let { part.element(it).name }
    return ElementRowState(
        shown,
        view.isHidden(shown),
        empty,
        rowProblem(id),
        source,
        part.elementsById[id]?.locked == true,
        outsideContext(id),
    )
}

/**
 * [feature] as its row shows it, [way] the way a face move took its face: equal to another where every word, mark and
 * icon of the row and what its buttons act on are the same, whatever its numbers, so an edit of a size composes the
 * row again only where the row shows something else for it (PERF-72).
 */
private class RowLook(val feature: Feature, way: FaceWay?) {
    private val shows = listOf(
        feature.id,
        feature.element,
        shownName(feature, way),
        feature.locked,
        iconOf(feature, way),
        kindOf(feature, way),
        wordOf(feature, way),
        tintKindOf(feature, way),
        feature.definition is SketchFeature,
        (feature.definition as? FaceConstraintFeature)?.let { it.held to it.moved },
        feature.definition.facesMoved,
    )

    override fun equals(other: Any?) = other is RowLook && other.shows == shows

    override fun hashCode() = shows.hashCode()
}

/**
 * The row of the feature [id], read by its id and compared by value: an edit that makes the part anew, as each step of
 * a drag does, composes again only the rows whose feature changed. What it says is read in [VolumeRow] alone, so an edit
 * that lists the rows anew, as a priority or a suppression does, passes over every row whose feature and words are as
 * they were.
 */
@Composable
private fun VolumeRowOf(session: Session, row: ListRow.OfVolume) {
    val id = row.id
    val said = remember(session, id) {
        derivedStateOf(structuralEqualityPolicy()) {
            session.part.featureOrNull(id)?.let { feature -> session.rowState(feature).let { RowLook(feature, it.way) to it } }
        }
    }
    VolumeRow(session, row, said, relationOf(session, Selection.Feature(id)))
}

/**
 * How [row] stands to the row selected at its level, read by the row itself: picking a row changes what a few rows say,
 * never which rows are listed, so the list is not made again for it, and only the rows whose mark changes compose.
 */
@Composable
private fun relationOf(session: Session, row: Selection): State<RowRelation?> = remember(session, row) {
    derivedStateOf(structuralEqualityPolicy()) {
        val part = session.part
        val scope = when (row) {
            is Selection.Feature -> part.featureOrNull(row.id)?.element
            is Selection.Element -> part.elementsById[row.id]?.parent
            else -> null
        }
        session.relations(scope)[row]
    }
}

/** The row of a volume, as [said]: its feature and all the row says of it, compared by value. */
@Composable
private fun VolumeRow(session: Session, row: ListRow.OfVolume, said: State<Pair<RowLook, RowState>?>, related: State<RowRelation?>) {
    val (look, state) = said.value ?: return
    val feature = look.feature
    val relation = related.value
    SideEffect { PanelWork.seen("VolumeRow") }
    val (problem, why, shown, hidden) = state
    val sketch = feature.definition is SketchFeature
    val datum = (feature.definition as? ConstructionFeature)?.datum
    val opens: (() -> Unit)? = if (state.opens) ({ opening(session, Selection.Feature(feature.id))?.invoke() }) else null
    // A sketch's row takes another sketch carried to it, to stand inside it.
    val takes = Into(feature.element, feature.id).takeIf { sketch }
    val toggle = { session.toggleFold(row) }
    val failed = problem != null
    // A face move is what it made: an extension, a cut, or both, whatever way its numbers are written.
    val way = state.way
    val tint = when {
        failed -> MaterialTheme.colorScheme.error
        why != null -> MaterialTheme.colorScheme.outline
        else -> tintOf(feature, way)
    }
    TreeRow(
        session,
        row,
        VOLUME_ROW,
        if (failed) Icons.Outlined.ErrorOutline else iconOf(feature, way),
        tint,
        toggle,
        iconWord = wordOf(feature, way),
        failed = problem,
        opens = opens,
        takes = takes,
        relation = relation,
    ) {
        Column(Modifier.weight(1f)) {
            RowName(session, Selection.Feature(feature.id), shownName(feature, way), dim = why != null || hidden || state.outside) { name ->
                session.update(feature.id) { it.copy(name = name) }
            }
            (why ?: state.retargeted)?.let { RowNote(it) }
        }
        // A linked copy, as Clone for each interaction makes, is marked as any instance is (owner, 2026-11-18).
        state.instanceOf?.let { source -> LinkMark(instanceCaption(source)) } ?: LinkMark(state.linked)
        LockMark(feature.locked)
        Caption(kindOf(feature, way))
        RowEnd {
            val holds = feature.definition as? FaceConstraintFeature
            when {
                // What holds faces to each other shows nothing of its own to hide: it leads to the faces it holds.
                holds != null -> AttachedLink(session, listOf(holds.held, holds.moved))
                // A sketch is no volume: it is drawn while it is edited, and has nothing to hide.
                sketch -> Unit
                // An edit of faces another feature made (moved, turned, drafted, deleted) has no volume of its own whose
                // eye could ever be used: it leads to the volume it edits instead (regression case 473).
                feature.definition.facesMoved.isNotEmpty() -> EditedLink(session, feature)
                else -> Visibility(session, shown, hidden)
            }
        }
    }
}

/**
 * What a volume's row says of [feature]: its problem, why it stands dimmed, what it shows and whether that is hidden,
 * whether it opens and whether it is linked; compared by value.
 */
private data class RowState(
    val problem: String?,
    val why: String?,
    val shown: Showing,
    val hidden: Boolean,
    val opens: Boolean = false,
    val linked: Boolean = false,
    val retargeted: String? = null,
    val instanceOf: String? = null,
    /** Where a face move took its face, as what it made says. */
    val way: FaceWay? = null,
    /** Outside the edit context open, dimmed. */
    val outside: Boolean = false,
)

private fun Session.rowState(feature: Feature): RowState {
    // A feature whose target is gone is paused, not failed: it waits for one to be picked in its place (report 589).
    val paused = pausedWhy(feature)
    val problem = rowProblem(feature)?.takeIf { paused == null }
    val why = when {
        paused != null -> paused
        problem != null -> problem
        feature.suppressed -> "suppressed"
        evaluation.outcomes[feature.id] == null -> Language.spoken.notApplied()
        meetsNothing(feature) -> Language.spoken.meetsNoVolume()
        else -> null
    }
    val shown = view.shownBy(Selection.Feature(feature.id))
    val opens = opening(this, Selection.Feature(feature.id)) != null
    val retargeted = if (why == null) targetChangeOf(feature.id)?.let { retargetedWords(feature, it) } else null
    val instanceOf = feature.link?.let { part.featureOrNull(it.source)?.name }
    return RowState(
        problem, why, shown, view.isHidden(shown), opens, isLinked(feature.id), retargeted, instanceOf, wayOf(feature),
        outside = outsideContext(feature.element),
    )
}

/** The one piece of a split [feature] acts on alone, if it acts on one alone. */
private fun pieceOf(feature: Feature): BodyId? = (feature.definition as? FaceMoveFeature)?.body

/** The pieces one side of a split left, several of them, in a row that folds them. */
@Composable
private fun PiecesRow(session: Session, row: ListRow.OfPieces) {
    val toggle = { session.toggleFold(row) }
    val shown = session.view.shownBy(row.stands)
    val hidden = session.view.isHidden(shown)
    TreeRow(session, row, PIECE_ROW, Icons.Outlined.Category, Included, toggle) {
        RowText(row.name, Modifier.weight(1f), dim = hidden)
        RowEnd { Visibility(session, shown, hidden) }
    }
}

/**
 * A row of a part not being edited, as the same row looks while the part is edited: its lead and fold arrow, icon, name
 * and kind, under the tag of its kind. A click opens the part for editing and picks what the row stands for there; until
 * then it is read only, never carried, renamed or hidden from here.
 */
@Composable
private fun OtherPartRow(session: Session, row: ListRow.InPart) {
    val toggle = { session.toggleFold(row) }
    val part = session.document.partsById[session.document.sourceOf(row.part)] ?: return
    val colors = MaterialTheme.colorScheme
    val shown = row.row
    val feature = (shown as? ListRow.OfVolume)?.let { part.featureOrNull(it.id) }
    val (tag, icon, tint) = when (shown) {
        is ListRow.OfElement -> Triple(ELEMENT_ROW, Icons.Outlined.Category, colors.primary)
        is ListRow.OfVolume -> Triple(VOLUME_ROW, feature?.let(::iconOf) ?: return, tintOf(feature))
        is ListRow.OfPiece -> Triple(PIECE_ROW, Icons.Outlined.ViewInAr, Included)
        is ListRow.OfPieces -> Triple(PIECE_ROW, Icons.Outlined.Category, Included)
        else -> return
    }
    val name = when (shown) {
        is ListRow.OfElement -> shown.element.name
        is ListRow.OfPiece -> shown.name
        is ListRow.OfPieces -> shown.name
        else -> feature?.name.orEmpty()
    }
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = ROW_HEIGHT)
            .testTag(tag)
            .clip(MaterialTheme.shapes.small)
            .pointerTarget()
            .clickable {
                session.view.enterPart(row.part)
                shown.stands?.let(session.view::select)
            }
            .padding(horizontal = ROW_PADDING),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowLead(row.depth, row.fold, toggle)
        Icon(
            iconPainter(icon),
            feature?.let(::wordOf),
            Modifier.padding(horizontal = 6.dp).size(ROW_ICON).testTag(ROW_KIND_ICON),
            tint = tint,
        )
        RowText(name, Modifier.weight(1f), dim = feature?.suppressed == true)
        feature?.let { Caption(kindOf(it)) }
        RowEnd {}
    }
}

/**
 * A half of a blend a cut divided: the blend's own icon, as it is a blend, and at its end the link to the blend's size,
 * which unlinks it to a size of its own, or links it back, the size it had kept.
 */
@Composable
private fun HalfRow(session: Session, row: ListRow.OfHalf) {
    val feature = session.part.featureOrNull(row.blend) ?: return
    val blend = feature.name
    TreeRow(session, row, HALF_ROW, iconOf(feature), tintOf(feature), toggle = {}) {
        RowText(row.name, Modifier.weight(1f), dim = feature.suppressed)
        RowEnd {
            val said = if (row.linked) Language.spoken.linkedToUnlinkToGiveIt(blend) else Language.spoken.itsOwnSizeLinkItTo(blend)
            HoverTooltip(tooltip = { Tip(said) }) {
                PanelButton(
                    if (row.linked) Icons.Outlined.Link else Icons.Outlined.LinkOff,
                    said,
                    modifier = Modifier.testTag(if (row.linked) HALF_LINKED else HALF_UNLINKED),
                ) {
                    session.blendHalvesOf(row.blend).firstOrNull { it.at == row.at }?.let { half ->
                        if (half.linked) session.unlinkHalf(half) else session.relinkHalf(half)
                    }
                }
            }
        }
    }
}

/** A derived volume, one piece of a split. */
@Composable
private fun PieceRow(session: Session, row: ListRow.OfPiece) {
    val toggle = { session.toggleFold(row) }
    val shown = session.view.shownBy(row.stands)
    val hidden = session.view.isHidden(shown)
    TreeRow(session, row, PIECE_ROW, Icons.Outlined.ViewInAr, Included, toggle) {
        RowText(row.name, Modifier.weight(1f), dim = hidden)
        RowEnd { Visibility(session, shown, hidden) }
    }
}

/**
 * The room before a row's icon, the same for every row of a level whatever it is: a step for each level it is in, and at
 * the list's own level a step for fold arrows only where a row there folds ([LocalGutter]), so a list of which nothing
 * folds starts at its edge. A row that holds rows has its fold arrow [fold] in the last step, under the icon of the row
 * it is in; so each level's icons stand one step in from those of the level it is in (owner, 2026-11-18).
 */
@Composable
private fun RowLead(depth: Int, fold: Boolean?, toggle: () -> Unit) {
    Box(Modifier.width(leadOf(depth, LocalGutter.current)).testTag(ROW_LEAD), contentAlignment = Alignment.CenterEnd) {
        if (fold != null) FoldButton(fold, toggle)
    }
}

/** How far a row [depth] levels in stands from the list's edge to its icon, with or without the list's own [gutter]. */
internal fun leadOf(depth: Int, gutter: Boolean) = STEP * depth + if (gutter) STEP else 0.dp

/** Whether the list's own level keeps room for fold arrows: only where a row there folds. */
private val LocalGutter = staticCompositionLocalOf { false }

/** Where the root of the panel's composition is in the window: found once by the panel, read by each row. */
private class RootInWindow {
    var offset: Offset = Offset.Zero
}

private val LocalRootInWindow = staticCompositionLocalOf { RootInWindow() }

/** Folds or opens an element's row, in the room before its icon. */
@Composable
private fun FoldButton(open: Boolean, toggle: () -> Unit) {
    val chevron = if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight
    PanelButton(
        chevron,
        if (open) Language.spoken.fold() else Language.spoken.unfold(),
        size = STEP,
        iconSize = FOLD_ICON,
        modifier = Modifier.testTag(ROW_FOLD),
        onClick = toggle,
    )
}

/**
 * The mark of a locked row: a closed lock, with its tooltip, never a button and never there for being selected, so a row
 * stands the same size picked or not (owner, 2026-11-20). Lock and Unlock are on the right button's menu, the action
 * bar and Ctrl+L.
 */
@Composable
private fun LockMark(locked: Boolean) {
    if (!locked) return
    HoverTooltip(tooltip = { Tip(LOCKED_TIP) }) {
        Box(Modifier.testTag(LOCK_MARK)) { RowIcon(Icons.Outlined.Lock, MaterialTheme.colorScheme.onSurfaceVariant, LOCKED_TIP) }
    }
}

/**
 * The room every row ends in, the same on every row whatever it holds (regression case 383): a button there, an eye or a
 * link, stands at the panel's edge in one column down the list, and a row with neither keeps the room empty.
 */
@Composable
private fun RowEnd(content: @Composable () -> Unit) {
    Box(Modifier.width(BUTTON).testTag(ROW_END), contentAlignment = Alignment.Center) { content() }
}

/** Selects the faces [faces] name, lit in the viewport and their rows lit, as a click on them there would. */
@Composable
private fun AttachedLink(session: Session, faces: List<FaceReference>) {
    PanelButton(Icons.Outlined.Link, Language.spoken.showWhatItHolds()) {
        val names = faces.map { it.value }.toSet()
        val found = session.view.shown.faces.filter { key -> !ofAnotherPart(key.body) && key.origins.any { it.value in names } }
        if (found.isNotEmpty()) session.view.select(Selection.Faces(found))
    }
}

/**
 * Selects what [feature] edits in place, the features that made the faces it moves, turns, drafts or deletes, as a click
 * on their rows would: the link an edit's row shows where a volume's row shows its eye (regression case 473).
 */
@Composable
private fun EditedLink(session: Session, feature: Feature) {
    PanelButton(Icons.Outlined.Link, EDITED_LINK_TITLE, modifier = Modifier.testTag(EDITED_LINK)) {
        val makers = feature.definition.facesMoved.map { makerOf(FaceName(it.value)) }.distinct().filter { it != feature.id }
        when (makers.size) {
            0 -> Unit
            1 -> session.view.select(Selection.Feature(makers.single()))
            else -> session.view.select(Selection.Rows(makers.map(Selection::Feature)))
        }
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
        if (hidden) Language.spoken.show() else Language.spoken.hide(),
        enabled = !shown.isEmpty(),
    ) { session.view.toggleHidden(shown) }
}

/**
 * The one row every row of the elements panel is, whatever it stands for: its lead and fold arrow, its [icon], then
 * what the row adds (its name, marks and end). Lit while the pointer is on it, filled while it is selected, selecting it
 * when clicked (Ctrl toggles it, Shift picks the range), its menu on the right button; a second click soon after [opens]
 * what it stands for, where that can be opened; a slow second click renames it. Every row can be carried: what it stands
 * for goes where it is let go, where the model lets it go there, and the row says why where not.
 */
@Composable
private fun TreeRow(
    session: Session,
    row: ListRow,
    tag: String,
    icon: ImageVector,
    tint: Color,
    toggle: () -> Unit,
    iconWord: String? = null,
    // What failed, said in full by the row's icon's tooltip where its icon marks a failure.
    failed: String? = null,
    opens: (() -> Unit)? = null,
    // The row it is as a place to carry rows into.
    takes: Into? = null,
    // How the row stands to the one selected at its level: built on by it, or building on it.
    relation: RowRelation? = null,
    content: @Composable RowScope.() -> Unit,
) {
    SideEffect { PanelWork.seen("TreeRow") }
    val stands = row.stands ?: return
    val carries = true
    val colors = MaterialTheme.colorScheme
    // Read so that the selection found anew, as each step of a drag makes it, composes the row again only where whether it
    // is selected, or holds what is picked, changed.
    val selected = remember(session, stands) {
        derivedStateOf(structuralEqualityPolicy()) { session.view.selection.showsRow(stands) }
    }.value
    val carry = LocalRowCarry.current
    val carried = carry?.carried == stands
    val target = takes != null && (carry?.over as? Drop.Inside)?.into == takes
    // What is picked on the model lives here: lit faintly, so the row says where (regression case 257).
    val holds = remember(session, stands) { derivedStateOf(structuralEqualityPolicy()) { session.holdsPick(stands) } }.value
    DisposableEffect(carry, stands, takes) { onDispose { carry?.forget(stands, takes) } }
    // What a press on the row found, read by its handlers alone, never by its composition: plain fields, not states, as
    // a list composes rows by the score where a pick jumps it to another assembly (2026-11-27).
    val press = remember { RowPress() }
    val doubleClick = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val scope = rememberCoroutineScope()
    val menu = LocalRowMenu.current
    val gutter = LocalGutter.current
    val rootInWindow = LocalRootInWindow.current
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = ROW_HEIGHT)
            .testTag(tag)
            .zIndex(if (carried) 1f else 0f)
            // Where the row stands and what the pointer does on it are read before it is drawn where it is carried, so
            // they go by where it stands.
            // In the window, by where the panel's root is in it, found once by the panel: asked of each row, the window
            // asked the system where it is on the screen, a row at a time (the RC buggy's rows, up to half a second).
            .onGloballyPositioned {
                press.origin = it.positionInRoot() + rootInWindow.offset
                if (takes != null && !carried) carry?.stands(takes, it.boundsInRoot().translate(rootInWindow.offset))
                if (carries && !carried) carry?.row(stands, it.boundsInRoot().translate(rootInWindow.offset))
            }
            .pointerSteps(Triple(stands, row.depth, gutter)) { step ->
                val deadZone = CARRY_DEAD_ZONE.toPx()
                val arrowEnd = (ROW_PADDING + leadOf(row.depth, gutter)).toPx()
                when (step.kind) {
                    StepKind.ENTER -> session.view.pointing = stands
                    StepKind.EXIT -> if (session.view.pointing == stands) session.view.pointing = null
                    // The right button picks the row, keeping the rows picked with it, and opens the menu for
                    // them where the pointer is.
                    // On the fold arrow, a press is the arrow's, no press on the row (report 656).
                    StepKind.PRESS -> if (row.fold != null && step.position.x < arrowEnd) {
                        Unit
                    } else if (step.buttons.isSecondaryPressed) {
                        if (stands !in session.view.selection.rows) session.view.select(stands)
                        step.consume()
                        menu(press.origin + step.position)
                    } else {
                        val at = step.uptimeMillis
                        press.again = press.lastPress?.let { at - it <= doubleClick } == true
                        press.toggling = step.keyboardModifiers.let { it.isCtrlPressed || it.isMetaPressed }
                        press.ranging = step.keyboardModifiers.isShiftPressed
                        press.lastPress = at
                        press.wasSelected = session.view.selection == stands
                        press.pressedAt = step.position
                    }
                    // Pulled past the dead zone, the row is carried with the pointer; what it stands for goes
                    // where it is let go.
                    StepKind.MOVE -> press.pressedAt?.takeIf { carries && carry != null }?.let { from ->
                        val pulled = step.position - from
                        if (carry?.carried != stands && pulled.getDistance() > deadZone) carry?.take(stands)
                        if (carry?.carried == stands) {
                            claim()
                            carry.pull(pulled, press.origin + step.position)
                        }
                    }
                    StepKind.RELEASE -> {
                        press.pressedAt = null
                        if (carry?.carried == stands) {
                            step.consume()
                            carry.letGo()
                        }
                    }
                    else -> Unit
                }
            }
            .graphicsLayer { translationY = if (carried) carry.by.y else 0f }
            // Lit under the pointer in the shape it is lit in when selected (regression case 236).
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
            // A bar at its start where the row selected at its level builds on it, or it builds on that row.
            .drawBehind {
                val bar = when (relation) {
                    RowRelation.BUILT_ON -> colors.primary
                    RowRelation.BUILDS_ON -> colors.tertiary
                    null -> null
                }
                bar?.let { drawRect(it, size = Size(RELATION_BAR.toPx(), size.height)) }
            }
            .pointerTarget()
            .clickable {
                press.renameLater?.cancel()
                val pickable = pickedTogether(stands, stands)
                if (!(press.ranging && pickable)) session.view.shownRows.anchor = stands
                when {
                    // The cut tool open takes a plane's or a sketch's row as what it cuts with.
                    session.cutWithRow(stands) -> press.lastPress = null
                    press.ranging && pickable -> {
                        press.lastPress = null
                        session.pickRowsTo(stands, keeping = press.toggling)
                    }
                    press.toggling && pickable -> {
                        press.lastPress = null
                        session.view.select(
                            toggledRow(session.view.selection, stands, { it in session.evaluation.datums }, session::isProfileRow),
                        )
                    }
                    press.again && opens != null -> {
                        press.lastPress = null
                        opens()
                    }
                    press.wasSelected && !press.again && session.view.renaming == null -> press.renameLater = scope.launch {
                        delay(doubleClick)
                        // Only while it is still what is picked: another row picked meanwhile, with Ctrl say, is not
                        // a slow second click on this one.
                        if (session.view.selection == stands) session.view.renaming = stands
                    }
                    else -> session.view.select(session.besideWaiting(stands))
                }
            }
            .padding(horizontal = ROW_PADDING),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowLead(row.depth, row.fold, toggle)
        val kindIcon = @Composable {
            Icon(iconPainter(icon), iconWord, Modifier.padding(horizontal = 6.dp).size(ROW_ICON).testTag(ROW_KIND_ICON), tint = tint)
        }
        if (failed == null) kindIcon() else HoverTooltip(tooltip = { Tip(failed) }, content = kindIcon)
        content()
    }
}

@Composable
private fun RowIcon(icon: ImageVector, tint: Color, description: String? = null) =
    Icon(iconPainter(icon), description, Modifier.padding(horizontal = 6.dp).size(ROW_ICON), tint = tint)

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
    // Each time it opens, from the name as it is now, never one held from before (an undo between): and what was not
    // typed in it is never taken, the field left by a click elsewhere included.
    var value by remember(stands, name) { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    var typed by remember(stands, name) { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    fun done(take: Boolean) {
        if (session.view.renaming != stands) return
        session.view.renaming = null
        value.text.trim().takeIf { take && typed && it.isNotEmpty() && it != name }?.let(rename)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Gone with the name taken, the field gives the keyboard back to the window, so its keys keep working.
    val home = LocalHome.current
    // Something else picked, a row clicked beside it or one added with Ctrl, ends it, as a click away does: what was
    // typed is taken, and the keyboard goes back to the window.
    val picked = session.view.selection
    val pickedAtOpen = remember { picked }
    LaunchedEffect(picked) {
        if (picked != pickedAtOpen) {
            done(take = true)
            home?.requestFocus()
        }
    }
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
        {
            if (it.text != value.text) typed = true
            value = it
        },
        modifier.padding(end = 4.dp).focusRequester(focus).then(keys).testTag(ROW_RENAME).onFocusChanged { state ->
            if (focused && !state.isFocused) done(take = true)
            focused = state.isFocused
        },
    )
}

private val ROW_HEIGHT = 32.dp
private val ROW_ICON = 18.dp

// A level in the tree: what is inside an element stands this far right of it, its fold button in that room.
private val STEP = 22.dp

/** The room at either end of a row, before its lead. */
private val ROW_PADDING = 2.dp

private val FOLD_ICON = 16.dp
private val PLACE_LINE = 2.dp

// The width of the bar marking how a row stands to the one selected.
private val RELATION_BAR = 3.dp

// How strongly a row is lit whose volume or element holds what is picked on the model.
private const val HOLDS_PICK = 0.4f

/** Marks the room each row of the elements panel ends in. */
const val ROW_END = "row-end"

/** Marks the room before each row's icon, its fold arrow, and the icon saying what the row is. */
const val ROW_LEAD = "row-lead"
const val ROW_FOLD = "row-fold"
const val ROW_KIND_ICON = "row-kind-icon"

/** The link an edit's row ends in, to the volume it edits, and its tooltip. */
const val EDITED_LINK = "edited-link"
private val EDITED_LINK_TITLE: String get() = Language.spoken.showWhatItEdits()

/** What [PanelWork] counts each time the rows are listed anew. */
internal const val LISTED = "ListRows"

/**
 * Whether what stands in [element] (null: the part itself) is outside the edit context open: its row is dimmed, never
 * left out, so the tree stands as it does outside any context (regression case 697).
 */
internal fun Session.outsideContext(element: ElementId?): Boolean {
    val context = view.editing ?: return false
    return element == null || element !in part.within(context)
}

/** What a press on a tree row found: where, when, with which keys, and the rename it may start. */
private class RowPress {
    /** Where the pointer was pressed on the row, as the row stands, not as it is drawn while carried. */
    var pressedAt: Offset? = null

    /**
     * When the last press came, and whether it came soon enough after the one before to make a double click ([again]):
     * timed by the events themselves, so a first click that keeps the app busy for a while still pairs with the second.
     */
    var lastPress: Long? = null
    var again = false

    /** A slow second click on the row already selected renames it in place, once no second click makes it a double. */
    var wasSelected = false
    var renameLater: Job? = null

    /**
     * Held at the press, Ctrl (Cmd on a Mac) adds the row to what is picked or takes it out ([toggling]), and Shift picks
     * every row drawn from the anchor to it ([ranging]), as in any file list (report 349).
     */
    var toggling = false
    var ranging = false

    /** Where the row stands in the window. */
    var origin = Offset.Zero
}
