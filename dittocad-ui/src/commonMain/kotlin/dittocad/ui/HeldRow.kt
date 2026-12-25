package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.testTag
import dittocad.kernel.geometry.Plane
import dittocad.model.document.FeatureId
import dittocad.viewport.FaceKey

/**
 * What the list under a held press offers beside the model's own faces, edges and vertices: a region of a sketch, a
 * sketch, or a place for a new one, said as [name]. [light] lights it while the row is pointed at, and [take] picks it.
 */
class HeldRow(val name: String, val light: (Boolean) -> Unit, val take: (adding: Boolean) -> Unit)

/** The row for [place], where a sketch being placed can go: chosen, the sketch starts there. */
internal fun Session.listed(place: SketchPlace): HeldRow = HeldRow(
    when (place) {
        is SketchPlace.OnPlane -> place.plane.words
        is SketchPlace.OnDatum -> nameOf(place.plane)
        is SketchPlace.OnFace -> describe(this, Selection.Faces(listOf(place.face))).orEmpty()
    },
    light = { on ->
        view.sketch.aimed = place.takeIf { on }
        view.pointing = place.lit()?.takeIf { on }?.let(::selectionOf)
    },
) { newSketchAt(place) }

/**
 * The list under a press held still at [at]: of [picks], everything on the model there, what the tool open can take, or
 * all where none is; and the regions of sketches there, as [under] finds those of the sketches it is given, with the
 * sketch whose [curve] is there. A tool that takes profiles is offered those first, and the press is the one chosen.
 */
internal fun Session.heldList(
    at: Offset,
    picks: List<Pick>,
    curve: FeatureId?,
    under: (Collection<FeatureId>) -> List<Input.Region>,
): Through? {
    val feature = view.inContext?.takeIf { view.sketch.feature == null }?.feature
    val definition = feature?.let(::definitionOf)
    fun chosen(listed: List<HeldRow>, picks: List<Pick>) =
        if (listed.size + picks.size > 1) Through(at, picks, listed = listed, chooses = true) else null
    return when {
        view.cut != null -> chosen(
            (listOfNotNull(curve) + under(sketchesShown).map { it.sketch }).distinct()
                .map { sketch -> listed(sketch) { cutWith(Cutter.OnProfile(sketch)) } },
            picks.filter { cutterOf(it) != null },
        )
        awaitsSketches -> chosen(
            under(sketchesShown).map { region -> listed(region) { pickWaitingRegion(region) } },
            picks.filter { PickKind.FACE in view.waiting?.command?.picks?.kinds.orEmpty() && isFlat(it) },
        )
        definition != null && regionSketchesOf(definition).isNotEmpty() -> chosen(
            under(regionSketchesOf(definition)).map { region -> listed(region) { toggleInput(feature, region) } },
            picks.filter { inputAt(feature, Under(it)) != null },
        )
        toolTaking(picks).isEmpty() && openTool() != null -> null
        else -> {
            val regions = if (openTool() == null && view.inPart) under(sketchesShown) else emptyList()
            val whole = curve?.takeIf { openTool() == null && view.inPart }
            val listed =
                regions.map { region -> listed(region) { adding -> pickRegion(region, adding) } } + listOfNotNull(whole).map { sketch ->
                    listed(sketch) { adding ->
                        val row = Selection.Feature(sketch)
                        view.select(if (adding) toggledRow(view.selection, row, isProfile = ::isProfileRow) else row)
                    }
                }
            val taken = toolTaking(picks)
            if (taken.isEmpty() && listed.isEmpty()) null else Through(at, taken, wholesOf(taken), listed = listed)
        }
    }
}

/** Those of [picks] the tool waiting for its picks takes, by the kinds it declares; all of them where none waits. */
private fun Session.toolTaking(picks: List<Pick>): List<Pick> {
    val kinds = view.waiting?.command?.picks?.kinds ?: return picks
    // A volume, or what holds it, is picked by any of its faces and edges.
    if (kinds.any { it !in PICKED_ALONE }) return picks
    return picks.filter { pick ->
        when (pick) {
            is Pick.OnFace -> PickKind.FACE
            is Pick.OnEdge -> PickKind.EDGE
            is Pick.OnVertex -> PickKind.VERTEX
            is Pick.OnDatum -> PickKind.FEATURE
        } in kinds
    }
}

private fun isFlat(pick: Pick) = pick is Pick.OnFace && pick.key.isOn(Plane::class) && toolOf(pick.key.body) == null

private fun Session.listed(region: Input.Region, take: (Boolean) -> Unit): HeldRow = HeldRow(
    regionsInWords(this, Selection.Regions(region.sketch, listOf(region.region))),
    light = { on ->
        view.through?.sketch = region.sketch.takeIf { on }
        view.regionHovered = region.takeIf { on }
        view.inContext?.hovered = region.takeIf { on }
    },
    take,
)

private fun Session.listed(sketch: FeatureId, take: (Boolean) -> Unit): HeldRow =
    HeldRow(nameOf(sketch), light = { on -> view.through?.sketch = sketch.takeIf { on } }, take)

/** The rows of what [through] lists beside the model's own, said as [names]: pointed at, lit; clicked, picked, Shift adding it. */
@Composable
internal fun HeldRows(session: Session, through: Through, names: List<String>, close: () -> Unit) {
    through.listed.forEachIndexed { index, listed ->
        var adding by remember { mutableStateOf(false) }
        MenuRow(
            names[index],
            onClick = {
                listed.light(false)
                // Closed first: what is chosen may open a tool, whose own list is another.
                close()
                listed.take(adding)
            },
            modifier = Modifier.testTag("$HELD_ROW:$index").pointerPresses(listed, PointerEventPass.Initial) { step ->
                when (step.kind) {
                    StepKind.ENTER -> listed.light(true)
                    StepKind.EXIT -> if (session.view.through === through) listed.light(false)
                    StepKind.PRESS -> adding = step.keyboardModifiers.addsToSelection
                    else -> Unit
                }
            },
        )
    }
}

// The kinds a press on the model picks as they are, each a thing of its own.
private val PICKED_ALONE = setOf(PickKind.FACE, PickKind.EDGE, PickKind.VERTEX, PickKind.FEATURE)

/** Marks each region, sketch or place in the list under a held press, by its place among them. */
const val HELD_ROW = "held-row"
