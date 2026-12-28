package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RotationAxis
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.linkTo
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.math.sign

/**
 * Profiles picked together, however each was picked: sketches whole and regions of them, from the elements panel or on
 * the model, and flat faces of the model; with the straight or curved [edges] picked beside them, which a revolve turns
 * about or a sweep runs along (owner, 2026-11-20: a face and a profile picked offer Extrude, Revolve and Sweep).
 */
internal class PickedProfiles(
    val sketches: List<Pair<FeatureId, List<String>?>>,
    val faces: List<FaceKey>,
    val edges: List<EdgeReference>,
) {
    val count get() = sketches.size + faces.size
}

/** Whether [row] is a profile: a sketch whole, or regions of one. */
internal fun Session.isProfileRow(row: Selection): Boolean = when (row) {
    is Selection.Regions -> true
    is Selection.Feature -> part.featureOrNull(row.id)?.definition is SketchFeature
    else -> false
}

/** The sketches and regions [selection] holds as profiles, in the order picked. */
internal fun Session.profileRows(selection: Selection): List<Selection> = selection.rows.filter(::isProfileRow)

/**
 * [selection], which holds profiles, with the faces, edges and vertices picked beside them as [change] makes them: a
 * face or an edge clicked with Ctrl beside a sketch picked is kept with it, never taking its place; null where no
 * profile is held.
 */
internal fun Session.besideProfiles(selection: Selection, change: (Selection.Mixed) -> Selection): Selection? {
    val profiles = profileRows(selection).takeIf { it.isNotEmpty() } ?: return null
    val now = selection.rows.firstOrNull { it.picks.each().isNotEmpty() }?.picks ?: Selection.Mixed(emptyList(), emptyList(), emptyList())
    return rowsOf(profiles + listOf(change(now)).filter { it != Selection.Empty })
}

/**
 * [selection] with [regions] of their sketch picked in place of what was picked of it before, kept beside every other
 * profile and the faces and edges picked with them; none, the sketch's row let go.
 */
internal fun Session.withRegions(selection: Selection, sketch: FeatureId, regions: List<String>): Selection {
    val others = selection.rows.filter { row ->
        (isProfileRow(row) || row.picks.each().isNotEmpty()) && row != Selection.Feature(sketch) &&
            (row as? Selection.Regions)?.sketch != sketch
    }
    val own = if (regions.isEmpty()) emptyList() else listOf(Selection.Regions(sketch, regions))
    return rowsOf(others + own).takeIf { it != Selection.Empty } ?: Selection.Feature(sketch)
}

/**
 * The profiles the selection picks, outside a sketch open: sketches, regions and flat faces of the model's own bodies,
 * and the edges beside them; null where nothing is picked that is a profile, or something is that is neither a profile
 * nor an edge: a corner, construction geometry, a face that is not flat, a volume.
 */
internal fun Session.profilesPicked(): PickedProfiles? {
    if (view.sketch.feature != null) return null
    val rows = view.selection.rows
    val picks = rows.filter { it.picks.each().isNotEmpty() }.map { it.picks }
    val others = rows.filter { !isProfileRow(it) && it.picks.each().isEmpty() }
    val faces = picks.flatMap { it.faces }
    val fit = picks.none { it.vertices.isNotEmpty() || it.datums.isNotEmpty() } &&
        faces.all { it.isOn(Plane::class) && toolOf(it.body) == null }
    if (others.isNotEmpty() || !fit) return null
    val sketches = rows.mapNotNull { row ->
        when (row) {
            is Selection.Regions -> row.sketch to row.regions
            is Selection.Feature -> row.id.takeIf { isProfileRow(row) }?.let { it to null }
            else -> null
        }
    }.takeIf { found -> found.all { sketchShown(it.first) } } ?: return null
    val edges = picks.flatMap { it.edges }.mapNotNull(::edgeReferenceOf).takeIf { it.size == picks.sumOf { pick -> pick.edges.size } }
    return edges?.let { PickedProfiles(sketches, faces, it) }?.takeIf { it.count > 0 }
}

/** Whether [sweep] can be made of every profile [picked] holds: a revolve needs one edge, or none and an axis of each. */
internal fun Session.sweepsAll(picked: PickedProfiles, sweep: Sweep): Boolean = when (sweep) {
    Sweep.REVOLVE -> picked.edges.size == 1 || (picked.edges.isEmpty() && picked.faces.all { revolveAxisOf(it, emptyList()) != null })
    Sweep.CUT -> picked.faces.isEmpty()
    else -> true
}

/**
 * Makes [sweep] of each profile [picked] holds, in one edit, so one undo takes them all: each in the element its sketch
 * is in, or the innermost holding its face, linked to what it was made from. A revolve turns about the edge picked, else
 * each about its own axis; a sweep runs along the edges picked, else all wait for the path clicked next, which each of
 * them then takes. Selects what is made.
 */
internal fun Session.sweepProfiles(picked: PickedProfiles, sweep: Sweep) {
    val from = view.selection
    val about = picked.edges.singleOrNull()?.let { RevolveAxis.About(RotationAxis.Edge(it)) }
    val path = PathReference.Edges(picked.edges)
    var next = part
    val ids = mutableListOf<FeatureId>()
    fun add(profile: ProfileDefinition, axis: RevolveAxis, onFace: Boolean, level: (FeatureDefinition) -> ElementId?) {
        val definition = sweep.makes(profile, path, about ?: axis, onFace)
        val (made, id) = next.made(freeName(sweep.noun, next.features.map { it.name }), definition, level(definition))
        next = made
        ids += id
    }
    picked.sketches.forEach { (sketch, regions) ->
        val feature = part.feature(sketch)
        val onFace = (feature.definition as? SketchFeature)?.sketch?.face != null
        add(ProfileDefinition.Sketched(sketch, regions), RevolveAxis.OfSketch(SketchDirection.Y), onFace) { feature.element }
    }
    picked.faces.forEach { face ->
        val own =
            revolveAxisOf(face, emptyList())?.let { RevolveAxis.About(RotationAxis.Edge(it)) } ?: RevolveAxis.OfSketch(SketchDirection.Y)
        add(ProfileDefinition.Face(linkTo(BodyId(face.body), face.name)), own, onFace = false) {
            part.levelFor(it, view.editing, evaluation)
        }
    }
    change(next)
    view.select(rowsOf(ids.map(Selection::Feature)))
    if (sweep == Sweep.SWEEP && picked.edges.isEmpty()) {
        view.pickingCurves = CurvePicking(ids.first(), ids.drop(1), madeAt = historyLength)
        return
    }
    // One made opens as anything made does, its value open to type over, seen so it shows; several are made whole.
    val one = ids.singleOrNull() ?: return madeWhole(ids, from)
    made(one, from)
    picked.sketches.singleOrNull()?.first?.let(::turnOffSquare)
}

/**
 * Looked at square on, as a sketch is drawn, what is swept from [sketch] would show as its outline, its depth and the
 * handle that drags it pointing at the eye: the view turns three-quarters about the sketch, on the side it was seen from.
 */
internal fun Session.turnOffSquare(sketch: FeatureId) {
    evaluation.sketches[sketch]?.frame?.let { frame ->
        val towards = view.camera.facing dot frame.z
        if (abs(towards) > SQUARE_ON) view.turning = frame.x - frame.y + frame.z * sign(towards)
    }
}

// A view this nearly along a sketch's normal looks at it square on.
private const val SQUARE_ON = 0.97
