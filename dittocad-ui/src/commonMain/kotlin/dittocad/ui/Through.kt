package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.viewport.HiddenLayer
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * What a press held still on the model reaches: everything under it that may be picked, listed at [at] on the screen,
 * then the [wholes] the nearest of them is in, and the one the list points at. [listed] is what else is there, a
 * sketch's regions, a sketch or a place for a new one, ahead of the picks where the list [chooses].
 */
class Through(
    val at: Offset,
    val picks: List<Pick>,
    val wholes: List<Selection> = emptyList(),
    val places: List<SnapPlace> = emptyList(),
    val items: List<SketchItem> = emptyList(),
    val listed: List<HeldRow> = emptyList(),
    chooses: Boolean = false,
) {
    var pointed: Pick? by mutableStateOf(null)

    /** The sketch the list points at, or at a region of, drawn while it does. */
    var sketch: FeatureId? by mutableStateOf(null)

    /**
     * Whether it lists what to choose the press as, a place to snap to, a sketch's round or its centre (owner report
     * 630), a place for a sketch, or a profile for the tool open, so letting go of the press picks nothing of itself.
     */
    val chooses: Boolean = chooses || places.isNotEmpty() || items.isNotEmpty()
}

/**
 * What the nearest face, edge or vertex of [picks] is in, as the list under a held press offers it after them (owner
 * reports 512 and 514): looking at the document whole, its part; in a part, the volume as the elements panel lists it,
 * its row, once (never a volume and an element of one name, regression case 698), then each element that holds it,
 * innermost first.
 */
internal fun Session.wholesOf(picks: List<Pick>): List<Selection> {
    val body = picks.firstNotNullOfOrNull { pick ->
        when (pick) {
            is Pick.OnFace -> pick.key.body
            is Pick.OnEdge -> pick.key.body
            is Pick.OnVertex -> pick.key.body
            is Pick.OnDatum -> null
        }
    } ?: return emptyList()
    if (!view.inPart) return listOf(Selection.Part(view.drawing.partOf(body)))
    val id = BodyId(body)
    val maker = part.featureOrNull(id.creator)
    val holders = maker?.element?.let { listOf(it) + part.ancestors(it) }.orEmpty()
    return listOf(maker?.let { Selection.Feature(it.id) } ?: Selection.Body(id)) + holders.map(Selection::Element)
}

/**
 * Everything under a press held still (owner reports 286, 512 and 514), listed where it was held: vertices and edges
 * seen within reach, construction geometry, every face, nearest first, then the vertices and edges hidden behind the
 * model, each named so no two rows read the same; then what the nearest is in ([wholesOf]): its volume and element, or
 * its part. Pointing at one lights
 * it on the model, over whatever is in front of it; a click picks it, Shift adding it; Escape or a click elsewhere
 * closes the list.
 */
@Composable
fun ThroughList(session: Session, through: Through) {
    fun close() {
        session.view.through = null
        session.view.pointing = null
    }
    val picked = through.picks.map { describe(session, selectionOf(it)).orEmpty() }
    val all = distinct(if (through.chooses) through.listed.map { it.name } + picked else picked + through.listed.map { it.name })
    val names = if (through.chooses) all.drop(through.listed.size) else all.take(picked.size)
    val others = if (through.chooses) all.take(through.listed.size) else all.drop(picked.size)
    Box(Modifier.offset { IntOffset(through.at.x.roundToInt(), through.at.y.roundToInt()) }) {
        DropdownMenu(expanded = true, onDismissRequest = ::close) {
            ClosesOnEscape(::close)
            if (through.chooses) HeldRows(session, through, others, ::close)
            through.picks.forEachIndexed { index, pick ->
                val stands = selectionOf(pick)
                var adding by remember { mutableStateOf(false) }
                MenuRow(
                    names[index],
                    onClick = {
                        session.pickThrough(pick, adding)
                        close()
                    },
                    modifier = Modifier.testTag("$THROUGH:$index").pointerPresses(pick, PointerEventPass.Initial) { step ->
                        when (step.kind) {
                            StepKind.ENTER -> {
                                through.pointed = pick
                                session.view.pointing = stands
                            }
                            StepKind.EXIT -> if (through.pointed == pick) {
                                through.pointed = null
                                session.view.pointing = null
                            }
                            StepKind.PRESS -> adding = step.keyboardModifiers.addsToSelection
                            else -> Unit
                        }
                    },
                )
            }
            through.places.forEachIndexed { index, place ->
                MenuRow(
                    place.name,
                    onClick = {
                        session.snapTo(place)
                        close()
                    },
                    modifier = Modifier.testTag("$THROUGH:$index").lighting(session, place.shows),
                )
            }
            SketchItemRows(session, through, ::close)
            if (!through.chooses) HeldRows(session, through, others, ::close)
            through.wholes.forEachIndexed { index, whole ->
                // Drawn as its row in the elements panel is: its icon, its name, its kind in grey (regression case 699).
                val look = session.wholeLook(whole)
                val tint = (whole as? Selection.Feature)?.let { session.part.featureOrNull(it.id) }
                    ?.let { tintOf(it, session.wayOf(it)) } ?: MaterialTheme.colorScheme.primary
                MenuRow(
                    look.name,
                    leading = look.icon?.let { icon -> { Icon(icon, null, Modifier.size(WHOLE_ICON), tint = tint) } },
                    trailing = look.kind?.let { kind -> { Caption(kind) } },
                    onClick = {
                        session.view.select(whole)
                        close()
                    },
                    modifier = Modifier.testTag("$THROUGH:${through.picks.size + index}").lighting(session, whole),
                )
            }
        }
    }
}

/** The rows of the round of an open sketch and its centre, under a held press: one chosen is picked, Shift adding it. */
@Composable
private fun SketchItemRows(session: Session, through: Through, close: () -> Unit) {
    val feature = session.view.sketch.feature ?: return
    val sketch = sketchOf(session, feature) ?: return
    val names = SketchNames(sketch, session.evaluation.sketches[feature])
    through.items.forEachIndexed { index, item ->
        val name = when (item) {
            is SketchItem.Curve -> names.curve(item.id)
            is SketchItem.Point -> sketch.curves.firstOrNull { it.centre == item.id }
                ?.let { Language.spoken.centreOf2(names.curve(it.id).replaceFirstChar(Char::lowercase)) } ?: names.point(item.id)
            else -> return@forEachIndexed
        }
        var adding by remember { mutableStateOf(false) }
        MenuRow(
            name,
            onClick = {
                session.chooseInSketch(feature, item, adding)
                close()
            },
            modifier = Modifier.testTag("$THROUGH:$index").pointerPresses(item, PointerEventPass.Initial) { step ->
                when (step.kind) {
                    StepKind.ENTER -> session.view.sketch.hovered = item
                    StepKind.EXIT -> if (session.view.sketch.hovered == item) session.view.sketch.hovered = null
                    StepKind.PRESS -> adding = step.keyboardModifiers.addsToSelection
                    else -> Unit
                }
            },
        )
    }
}

/** Lights [shows] on the model while the pointer is over the row. */
private fun Modifier.lighting(session: Session, shows: Selection): Modifier = pointerPresses(shows, PointerEventPass.Initial) { step ->
    when (step.kind) {
        StepKind.ENTER -> session.view.pointing = shows
        StepKind.EXIT -> if (session.view.pointing == shows) session.view.pointing = null
        else -> Unit
    }
}

/**
 * [pick] chosen from the list: to a tool that waits for picks, one, as a click on it is; in an edit context, added to what the feature acts on or taken away where it has it, as a
 * click there does (regression case 394); elsewhere exactly what was chosen is selected, Shift [adding] it, never what it is
 * in: a face chosen while the document is looked at whole is that face, where a click on it picks its part.
 */
internal fun Session.pickThrough(pick: Pick, adding: Boolean) {
    val feature = view.inContext?.takeIf { view.sketch.feature == null }?.feature
    val input = feature?.let { inputAt(it, Under(pick)) }
    val face = (pick as? Pick.OnFace)?.key?.takeIf { !view.inPart }
    when {
        view.cut != null -> cutWithPick(pick)
        view.waiting != null || view.construct != null -> view.constructClicked(pick)
        feature != null && input != null -> toggleInput(feature, input)
        face != null -> view.select(
            view.selection.picks.takeIf { adding }
                ?.let { now -> picked(if (face in now.faces) now.faces - face else now.faces + face, now.edges, now.vertices, now.datums) }
                ?: Selection.Faces(listOf(face)),
        )
        else -> view.select(pick, adding)
    }
}

/** What picking [pick] selects. */
internal fun selectionOf(pick: Pick): Selection = when (pick) {
    is Pick.OnFace -> Selection.Faces(listOf(pick.key))
    is Pick.OnEdge -> Selection.Edges(listOf(pick.key))
    is Pick.OnVertex -> Selection.Vertices(listOf(pick.key))
    is Pick.OnDatum -> Selection.Feature(pick.feature)
}

/** [names] with each that more than one row shares numbered in order, so no two read the same. */
internal fun distinct(names: List<String>): List<String> {
    val counts = names.groupingBy { it }.eachCount()
    val seen = mutableMapOf<String, Int>()
    return names.map { name ->
        if (counts.getValue(name) >
            1
        ) {
            Language.spoken.t1AlsoSeenNameIt2(name, (seen.getOrElse(name) { 0 } + 1).also { seen[name] = it })
        } else {
            name
        }
    }
}

/**
 * The same as [hiddenDrawings], as layers for the GPU to draw: what is selected, then the face pointed at in the list,
 * each with its colour, strength and stripes in pixels.
 */
@Composable
internal fun hiddenLayers(session: Session): List<HiddenLayer> {
    val colour = MaterialTheme.colorScheme.primary.toArgb()
    val (gap, width) = with(LocalDensity.current) { STRIPE_GAP.toPx() to STRIPE_WIDTH.toPx() }
    // Found again only where the selection, the scene or what is see-through changed: the same list every frame the view
    // turns, which the GPU then marks nothing anew for (regression case 628).
    val selected by remember(session) {
        derivedStateOf {
            highlightedFaces(session, session.view.selection).filterNot { session.view.seeThrough(it.body) }
                .takeIf { session.view.selectionThrough }.orEmpty()
        }
    }
    val pointed = (session.view.through?.pointed as? Pick.OnFace)?.key?.takeUnless { session.view.seeThrough(it.body) }
    return listOfNotNull(
        selected.takeIf { it.isNotEmpty() }?.let { HiddenLayer(it, colour, SELECTED_BEHIND, SELECTED_STRIPE, gap, width) },
        pointed?.let { HiddenLayer(listOf(it), colour, POINTED_BEHIND, POINTED_STRIPE, gap, width) },
    )
}

/** Marks each entry of the list of faces under a held press, by its place in the list, nearest first. */
const val THROUGH = "through"

// The face pointed at in the list under a held press: plain to see.
private const val POINTED_BEHIND = 0.15f
private const val POINTED_STRIPE = 0.6f

// The selection through what is in front of it: fainter than a face pointed at in the list.
private const val SELECTED_BEHIND = 0.08f
private const val SELECTED_STRIPE = 0.3f
private val STRIPE_GAP = 7.dp
private val STRIPE_WIDTH = 2.dp

/** How a whole under a held press is drawn, as its row in the elements panel: its [name], [icon] and [kind]. */
internal data class WholeLook(val name: String, val icon: ImageVector?, val kind: String? = null)

/** [whole]'s look, the same as its row's in the elements panel (regression case 699). */
internal fun Session.wholeLook(whole: Selection): WholeLook = when (whole) {
    is Selection.Feature -> part.featureOrNull(whole.id)?.let { feature ->
        val way = wayOf(feature)
        WholeLook(feature.name, iconOf(feature, way), kindOf(feature, way))
    }
    is Selection.Element -> part.elementsById[whole.id]?.let { WholeLook(it.name, Icons.Outlined.Category) }
    is Selection.Part -> document.partsById[whole.id]?.let { WholeLook(it.name, Icons.Outlined.ViewInAr) }
    else -> null
} ?: WholeLook(describe(this, whole).orEmpty(), null)

// A whole's icon, as large as a row's in the elements panel.
private val WHOLE_ICON = 18.dp
