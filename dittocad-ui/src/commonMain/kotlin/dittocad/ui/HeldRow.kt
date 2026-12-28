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
import dittocad.model.document.BlendFeature
import dittocad.model.document.FeatureId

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
 * A press held still at a place: the list of everything under it that the open tool can take, or that can be picked, to
 * pick one through the others, a round face picked listing its rims after it; where something waits for a place, on a
 * round face, the places on it to snap to instead.
 */
internal fun Session.listThrough(picture: Picture, at: Offset) {
    if (waitsForPlace) {
        // Waiting for a place, the list offers places to snap to, never things to pick (owner, 2026-11-26): on a round
        // face its rims and centres, elsewhere everything under the press; the planes through the origin where they show.
        val places = planePlaces(picture.aim, at) + picture.placesAt(this, at).ifEmpty { picture.placesThrough(this, at) }
        view.through = places.takeIf { it.isNotEmpty() }?.let { Through(at, emptyList(), places = it) }
        return
    }
    if (view.sketch.placing) {
        val places = placesUnder(picture.aim, at, picture.planesAt(at), picture.reach)
        view.through = places.takeIf { it.size > 1 }?.let { Through(at, emptyList(), listed = it.map(::listed), chooses = true) }
        return
    }
    val found = picture.everythingAt(at)
    val picks = rimsPicked(found) { body -> picture.pickables.edgesOf(body).map { it.key } }?.let { (face, rims) ->
        found.flatMap { pick -> if (pick == Pick.OnFace(face)) listOf(pick) + rims.map(Pick::OnEdge) else listOf(pick) }
    } ?: found
    view.through = heldList(at, picks, picture)
}

internal fun Session.heldList(at: Offset, picks: List<Pick>, picture: Picture): Through? {
    val aim = picture.aim
    val reaches = picture.reaches
    val curves by lazy { pathCurves().under(aim, at, reaches.second, ::sketchShown) }
    val sketches by lazy { curves.map { it.sketch }.distinct() }
    val regions by lazy { regionsUnder(this, aim.camera, aim.size, at) }
    val profiles by lazy { (sketches + regions.map { it.sketch }).distinct() }
    val kinds = view.waiting?.command?.picks?.kinds
    val feature = view.inContext?.feature
    val path = view.pickingCurves?.feature
    fun chosen(listed: List<HeldRow>, taken: List<Pick>) =
        Through(at, taken, listed = listed, chooses = true).takeIf { listed.isNotEmpty() || taken.isNotEmpty() }
    return when {
        view.cut != null -> chosen(
            profiles.map { sketch -> listed(sketch) { cutWith(Cutter.OnProfile(sketch)) } },
            picks.filter { cutterOf(it) != null },
        )
        awaitsSketches -> chosen(
            regions.map { region -> listed(region) { pickWaitingRegion(region) } } + waitingSketches(sketches),
            picks.filter { PickKind.FACE in kinds.orEmpty() && isFlat(it) },
        )
        kinds != null -> waitingList(at, picks, kinds) { waitingSketches(profiles) }
        view.construct != null -> picks.filter(::constructionTakes).takeIf { it.isNotEmpty() }?.let { Through(at, it) }
        view.waitsForField -> chosen(
            planeField()?.let { planeRows(aim, at, it) }.orEmpty(),
            picks.filter { fieldTakes(it, picture.datums.shown) },
        )
        path != null -> chosen(
            curves.map { curve -> listed(curve) { adding -> pickCurve(curve, adding, joined = false) } } + regionRows(path) { regions },
            picks.filter { it is Pick.OnEdge && takesEdges(path) && pickedEdgeReference(it.key) != null },
        )
        feature != null -> contextList(feature, picks, at, { regions }) { curves }
        else -> {
            val rows = if (view.inPart && openTool() == null) {
                sketchRows(regions, profiles) + pointRows(aim, at, reaches.first) + planeRows(aim, at) { plane ->
                    newSketchAt(SketchPlace.OnPlane(plane))
                }
            } else {
                emptyList()
            }
            Through(at, picks, wholesOf(picks), listed = rows).takeIf { picks.isNotEmpty() || rows.isNotEmpty() }
        }
    }
}

private fun Session.planeRows(aim: Aim, at: Offset, take: (OriginPlane) -> Unit) = aim.planesUnder(at).map { (plane) ->
    HeldRow(plane.words, { on -> view.through?.plane = plane.takeIf { on } }) { take(plane) }
}

private fun Session.regionRows(feature: FeatureId, regions: () -> List<Input.Region>): List<HeldRow> {
    if (definitionOf(feature)?.takesProfiles != true) return emptyList()
    return regions().filter { inputAt(feature, Under(null, region = it)) != null }.map { region ->
        listed(region) { toggleInput(feature, region) }
    }
}

private fun Session.contextList(
    feature: FeatureId,
    picks: List<Pick>,
    at: Offset,
    regions: () -> List<Input.Region>,
    curves: () -> List<SketchCurveKey>,
): Through? {
    val definition = definitionOf(feature) ?: return null
    val taken = picks.filter { inputAt(feature, Under(it)) != null }
    val volumes = if (definition is BlendFeature) {
        picks.mapNotNull { wholeAt(feature, Under(it)) as? Input.Volume }.distinct().map { volume ->
            val row = Selection.Body(volume.body)
            HeldRow(wholeLook(row).name, { on -> view.pointing = row.takeIf { on } }) { toggleInput(feature, volume) }
        }
    } else {
        emptyList()
    }
    val inputs = regionRows(feature, regions)
    val paths = if (pathOf(feature) == null) {
        emptyList()
    } else {
        curves().mapNotNull { curve ->
            acyclic(feature, Input.Curve(curve))?.let { input -> listed(curve) { toggleInput(feature, input) } }
        }
    }
    val rows = inputs + paths + volumes
    return Through(at, taken, listed = rows, chooses = definition.takesProfiles || paths.isNotEmpty())
        .takeIf { taken.isNotEmpty() || rows.isNotEmpty() }
}

private fun Session.waitingList(at: Offset, picks: List<Pick>, kinds: Set<PickKind>, sketches: () -> List<HeldRow>): Through? {
    val taken = picks.filter { waitingTakes(it, kinds) }
    val wholes = wholesOf(picks).filter {
        when (it) {
            is Selection.Part -> PickKind.PART in kinds
            is Selection.Element -> PickKind.ELEMENT in kinds
            is Selection.Feature -> PickKind.VOLUME in kinds
            is Selection.Body -> PickKind.VOLUME in kinds
            else -> false
        }
    }
    val rows = if (view.waiting?.command?.id == Commands.CUT) sketches() else emptyList()
    return Through(at, taken, wholes, listed = rows, chooses = true)
        .takeIf { taken.isNotEmpty() || wholes.isNotEmpty() || rows.isNotEmpty() }
}

private fun Session.waitingSketches(sketches: List<FeatureId>) =
    sketches.map { sketch -> listed(sketch) { view.select(besideWaiting(Selection.Feature(sketch))) } }

private fun Session.pointRows(aim: Aim, at: Offset, reach: Float): List<HeldRow> {
    val selected = selectedSketches(this).toSet()
    if (selected.isEmpty()) return emptyList()
    return pathCurves().pointsUnder(aim, at, reach, selected).map { point ->
        val name = sketchedPointsInWords(this, Selection.SketchedPoints(point.sketch, listOf(point.point)))
        HeldRow(name, { on -> view.sketchPointHovered = point.takeIf { on } }) { adding -> pickSketchPoint(point, adding) }
    }
}

private fun Session.sketchRows(regions: List<Input.Region>, sketches: List<FeatureId>) =
    regions.map { region -> listed(region) { adding -> pickRegion(region, adding) } } + sketches.map { sketch ->
        listed(sketch) { adding ->
            val row = Selection.Feature(sketch)
            view.select(if (adding) toggledRow(view.selection, row, isProfile = ::isProfileRow) else row)
        }
    }

private fun Session.listed(curve: SketchCurveKey, take: (Boolean) -> Unit): HeldRow {
    val names = SketchNames(checkNotNull(sketchOf(this, curve.sketch)), evaluation.sketches[curve.sketch])
    return HeldRow(
        names.curve(curve.curve),
        light = { on ->
            view.pickingCurves?.hovered = curve.takeIf { on }
            view.inContext?.hovered = Input.Curve(curve).takeIf { on }
        },
        take,
    )
}

internal fun isFlat(pick: Pick) = pick is Pick.OnFace && pick.key.isOn(Plane::class) && toolOf(pick.key.body) == null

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

/** Marks each region, sketch or place in the list under a held press, by its place among them. */
const val HELD_ROW = "held-row"
