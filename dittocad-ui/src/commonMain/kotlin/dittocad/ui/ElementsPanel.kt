package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.JoinInner
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.FeatureOutcome

/** Marks each part's row in the elements panel, each element's, and each volume's. */
const val PART_ROW = "part-row"
const val ELEMENT_ROW = "element-row"
const val VOLUME_ROW = "volume-row"

/** A volume shaping a body: the feature whose volume it is, and whether it adds to the body or takes from it. */
data class Volume(val feature: FeatureId, val adds: Boolean)

/** A body and the volumes it is made of, in the order they applied. */
data class Composition(val body: BodyId, val volumes: List<Volume>)

/**
 * The part's bodies, each with the volumes it is made of, read from what each feature did when it applied: the volume
 * that made it, those joined to it, with what the bodies a join merged into it were made of, and those cut from it.
 */
fun compositionOf(part: Part, evaluation: Evaluation): List<Composition> {
    val features = part.features.associateBy { it.id }
    val made = evaluation.order.fold(emptyMap<BodyId, List<Volume>>()) { volumes, id ->
        val done = evaluation.outcomes[id] as? FeatureOutcome.Done ?: return@fold volumes
        val joins = features[id]?.let(::joins) == true
        val volume = Volume(id, adds = joins || done.created.isNotEmpty())
        val merged = if (joins) done.removed.flatMap { volumes[it].orEmpty() } else emptyList()
        val modified = done.modified.mapIndexed { index, body ->
            body to volumes[body].orEmpty() + (if (index == 0) merged else emptyList()) + volume
        }
        volumes - done.removed.toSet() + done.created.associateWith { listOf(volume) } + modified
    }
    return evaluation.bodies.keys.sorted().map { Composition(it, made[it].orEmpty()) }
}

private fun joins(feature: Feature): Boolean = feature.definition.operation is Operation.Join

/** What a feature does, in a word. */
fun kindOf(feature: Feature): String = when (val definition = feature.definition) {
    // What it does to the bodies is its icon's to say, as an extrusion's is.
    is FeatureDefinition.Code -> "code"
    is FeatureDefinition.Sketch -> "sketch"
    is FeatureDefinition.PressPull -> "press-pull"
    is FeatureDefinition.Blend -> definition.shape.word
    is FeatureDefinition.Revolve -> "revolve"
    is FeatureDefinition.Pattern -> "pattern"
    is FeatureDefinition.Mirror -> "mirror"
    is FeatureDefinition.Construction -> when (definition.datum) {
        is Datum.Plane -> "plane"
        is Datum.Line -> "line"
        is Datum.ThroughPoints -> "plane"
    }
    is FeatureDefinition.Extrude -> when (definition.operation) {
        Operation.NewBody -> "extrude"
        is Operation.Cut -> "cut"
        is Operation.Join -> "join"
        is Operation.Intersect -> "intersect"
    }
}

/** Whether a feature adds material, as making or joining a body does, rather than taking it away. */
private fun adds(feature: Feature): Boolean = when (feature.definition.operation) {
    is Operation.Cut, is Operation.Intersect -> false
    else -> true
}

private fun intersects(feature: Feature): Boolean = feature.definition.operation is Operation.Intersect

/** Opens the part's right-button menu at a place in the window, for what was just picked. */
val LocalRowMenu = staticCompositionLocalOf<(Offset) -> Unit> { {} }

/**
 * The elements panel: the document's parts, and under the one being edited what it, or the element being edited in
 * place, is composed of, not its history. Each part is opened for editing with its edit button or a double click. Its
 * elements come first, each opened in place the same way, then its own volumes in the order they apply, those that add
 * and those that take away, each with its state. Bodies can be hidden by the part, the element or the volume that made
 * them. Pointing at a row lights what it stands for in the viewport, and a click selects it.
 */
@Composable
fun ElementsContent(session: Session) {
    val folded = remember { mutableStateMapOf<ElementId, Boolean>() }
    HintedColumn(MaterialTheme.colorScheme.surfaceContainer, Modifier.padding(horizontal = 6.dp)) {
        session.document.parts.forEach { part ->
            val editing = session.view.inPart && part.id == session.active
            PartRow(session, part, editing)
            if (editing) ScopeRows(session, session.view.editing, depth = 1, folded)
        }
    }
}

@Composable
private fun PartRow(session: Session, part: Part, editing: Boolean) {
    val bodies = session.view.drawing.bodiesOf(part.id)
    val hidden = bodies.isNotEmpty() && bodies.all { it in session.view.hidden }
    val colors = MaterialTheme.colorScheme
    TreeRow(session, Selection.Part(part.id), PART_ROW, opens = { session.view.enterPart(part.id) }) {
        RowIcon(Icons.Outlined.ViewInAr, if (editing) colors.primary else colors.onSurfaceVariant)
        RowText(part.name, Modifier.weight(1f), dim = hidden)
        if (!editing) PanelButton(Icons.Outlined.Edit, "Edit") { session.view.enterPart(part.id) }
        if (bodies.isNotEmpty()) Visibility(session, bodies, hidden)
    }
}

@Composable
private fun ScopeRows(session: Session, scope: ElementId?, depth: Int, folded: MutableMap<ElementId, Boolean>) {
    val part = session.part
    val elements = part.elements.filter { it.parent == scope }
    elements.sortedBy { it.id }.forEach { element ->
        val open = folded[element.id] != true
        ElementRow(session, element, depth, open) { folded[element.id] = open }
        if (open) ScopeRows(session, element.id, depth + 1, folded)
    }
    val own = part.features.filter { it.element == scope }
    // Sketches first: they are solved before any feature applies, and the features after them sweep them.
    val sketches = own.filter { it.definition is FeatureDefinition.Sketch }
    val applied = session.evaluation.order.mapNotNull { id -> own.firstOrNull { it.id == id } }
    // Volumes line up under their elements' icons where elements fold beside them, and with the panel's title where none do.
    val under = INDENT * depth + if (elements.isEmpty()) 0.dp else FOLD_SPACE
    (sketches + applied + own.filterNot { it in applied || it in sketches }).forEach {
        VolumeRow(session, it, under)
        // The sketch open lists what it is composed of under its own row.
        SketchElementRows(session, it.id, under)
    }
}

@Composable
private fun ElementRow(session: Session, element: Element, depth: Int, open: Boolean, toggle: () -> Unit) {
    val made = session.bodiesMadeIn(element.id)
    val hidden = made.isNotEmpty() && made.all { it in session.view.hidden }
    TreeRow(session, Selection.Element(element.id), ELEMENT_ROW, opens = { session.view.enter(element.id) }) {
        Spacer(Modifier.width(INDENT * depth))
        PanelButton(
            if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            if (open) "Fold" else "Unfold",
            onClick = toggle,
        )
        RowIcon(Icons.Outlined.Category, MaterialTheme.colorScheme.primary)
        RowText(element.name, Modifier.weight(1f), dim = hidden)
        PanelButton(Icons.Outlined.Edit, "Edit in place") { session.view.enter(element.id) }
        if (made.isNotEmpty()) Visibility(session, made, hidden)
    }
}

@Composable
private fun VolumeRow(session: Session, feature: Feature, indent: Dp) {
    val outcome = session.evaluation.outcomes[feature.id]
    val why = when {
        outcome is FeatureOutcome.Failed -> Units.written(outcome.problem.said)
        feature.suppressed -> "suppressed"
        outcome == null -> "not applied"
        else -> null
    }
    val made = session.scene.bodies.map { BodyId(it.id) }.filter { it.creator == feature.id }.toSet()
    val hidden = made.isNotEmpty() && made.all { it in session.view.hidden }
    val sketch = feature.definition is FeatureDefinition.Sketch
    val opens = when {
        sketch -> ({ session.openSketch(feature.id) })
        session.part.isOperation(feature.id) -> ({ session.view.enter(session.view.editing, feature.id) })
        else -> null
    }
    TreeRow(session, Selection.Feature(feature.id), VOLUME_ROW, opens = opens) {
        Spacer(Modifier.width(indent))
        val failed = outcome is FeatureOutcome.Failed
        val adds = adds(feature)
        val icon = when {
            failed -> Icons.Outlined.ErrorOutline
            sketch -> Icons.Outlined.Draw
            adds -> Icons.Outlined.AddCircleOutline
            intersects(feature) -> Icons.Outlined.JoinInner
            else -> Icons.Outlined.RemoveCircleOutline
        }
        val tint = when {
            failed -> MaterialTheme.colorScheme.error
            why != null -> MaterialTheme.colorScheme.outline
            sketch -> MaterialTheme.colorScheme.primary
            adds -> Included
            else -> MaterialTheme.colorScheme.error
        }
        RowIcon(icon, tint)
        Column(Modifier.weight(1f)) {
            RowText(feature.name, dim = why != null || hidden)
            why?.let { Caption(it, Modifier.padding(bottom = 4.dp)) }
        }
        Caption(kindOf(feature), Modifier.padding(end = if (made.isEmpty()) 8.dp else 0.dp))
        if (made.isNotEmpty()) Visibility(session, made, hidden)
    }
}

/** Shows or hides [bodies] together. */
@Composable
private fun Visibility(session: Session, bodies: Set<BodyId>, hidden: Boolean) {
    PanelButton(if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (hidden) "Show" else "Hide") {
        bodies.forEach { session.view.setHidden(it, !hidden) }
    }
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
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selected = session.view.selection == stands
    val doubleClick = LocalViewConfiguration.current.doubleTapTimeoutMillis
    // When the last press came, and whether it came soon enough after the one before to make a double click: timed by the
    // events themselves, so a first click that keeps the app busy for a while still pairs with the second.
    var lastPress by remember { mutableStateOf<Long?>(null) }
    var again by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val menu = LocalRowMenu.current
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = ROW_HEIGHT)
            .testTag(tag)
            .background(if (selected) colors.secondaryContainer else Color.Transparent, MaterialTheme.shapes.small)
            .onGloballyPositioned { origin = it.positionInWindow() }
            .pointerInput(stands) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> session.view.pointing = stands
                            PointerEventType.Exit -> if (session.view.pointing == stands) session.view.pointing = null
                            // The right button picks the row and opens the menu for it where the pointer is.
                            PointerEventType.Press -> if (event.buttons.isSecondaryPressed) {
                                session.view.select(stands)
                                event.changes.forEach { it.consume() }
                                menu(origin + event.changes.first().position)
                            } else {
                                val at = event.changes.first().uptimeMillis
                                again = lastPress?.let { at - it <= doubleClick } == true
                                lastPress = at
                            }
                        }
                    }
                }
            }
            .clickable {
                if (again && opens != null) {
                    lastPress = null
                    opens()
                } else {
                    session.view.select(stands)
                }
            }
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun RowIcon(icon: ImageVector, tint: Color) = Icon(icon, null, Modifier.padding(horizontal = 6.dp).size(ROW_ICON), tint = tint)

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
private val INDENT = 18.dp

// Where a volume's icon starts, under its element's fold button.
private val FOLD_SPACE = 28.dp
