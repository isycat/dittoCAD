package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Operation
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.SketchPoints
import dittocad.model.evaluation.Tie
import dittocad.model.evaluation.centreAt
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.plainStanding
import dittocad.model.evaluation.planeOf
import dittocad.model.evaluation.point
import dittocad.viewport.FaceKey

/**
 * What a solid added by a command stands on, read from what is picked: at most one flat face, and at most one point (a
 * vertex, a construction point, a sketch's point or a round edge's centre), at least one of the two. The point is named
 * as a link names it only when asked for, [point] null where none is picked or it cannot be named so it lasts.
 */
internal class PrimitivePicks(val face: FaceKey?, val point: () -> Anchor?)

/** Whether a solid added can stand on what [row] picks: faces, edges, vertices, construction or a sketch's points. */
private fun placesAPrimitive(row: Selection): Boolean = when (row) {
    is Selection.Faces, is Selection.Edges, is Selection.Vertices -> true
    is Selection.Mixed, is Selection.Feature, is Selection.SketchedPoints -> true
    else -> false
}

/**
 * The face and the point picked that a solid added now stands on, counted from the picks alone; null where neither is
 * picked, more than one of either is, or anything else is (a curved face, a straight edge, a plane, a line or a volume).
 */
internal fun Session.primitivePicks(): PrimitivePicks? {
    val rows = view.selection.rows.takeIf { it.all(::placesAPrimitive) } ?: return null
    val picks = rows.map { it.picks }
    val faces = picks.flatMap { it.faces }
    val rounds = picks.flatMap { it.edges }
    val datums = (picks.flatMap { it.datums } + rows.mapNotNull { (it as? Selection.Feature)?.id }).distinct()
    val shown = datums.map { evaluation.datums[it] }
    val sketched = rows.filterIsInstance<Selection.SketchedPoints>().sumOf { it.points.size }
    val points = picks.sumOf { it.vertices.size } + rounds.size + shown.size + sketched
    val placeable = faces.all { it.face.surface is Plane } && rounds.all { it.edge.curve is Circle } &&
        shown.all { it is DatumGeometry.Point }
    val onePlace = faces.size <= 1 && points <= 1 && faces.size + points > 0
    if (!placeable || !onePlace) return null
    return PrimitivePicks(faces.singleOrNull()) {
        rounds.singleOrNull()?.let { centreAt(active, BodyId(it.body), (it.edge.curve as Circle).frame.origin, evaluation.bodies) }
            ?: pickedPlaces().points.singleOrNull()
    }
}

/**
 * Where a solid [definition] added now stands, from what is picked (Model: attributes, links): on the flat face picked,
 * its own Z out of the face and its own X along the face's, its origin at the point picked or else at the face's
 * centroid; at the point picked alone, turned as a solid added without picks is. Each is a link, so it follows the face
 * and the point as edits move them. Null where nothing picked places it.
 */
internal fun Session.primitivePlace(definition: FeatureDefinition): ((FeatureId) -> TiedPlace)? {
    val picked = primitivePicks() ?: return null
    return standingOn(part.levelFor(definition, view.editing, evaluation), picked.face, picked.point())
}

/**
 * Where a solid at [level] stands: on [face], flat, out of it at [point] or else at its centroid; at [point] alone where
 * no face is given. Null where neither is, or where they cannot be named so the links last.
 */
private fun Session.standingOn(level: ElementId?, face: FaceKey?, point: Anchor?): ((FeatureId) -> TiedPlace)? {
    val bodies = evaluation.bodies
    val plane = face?.let { planeOf(FaceReference(it.face.name.value), listOfNotNull(bodies[BodyId(it.body)])) }
    val at = point ?: face?.let { Anchor.Centroid(active, listOf(linkTo(BodyId(it.body), it.face.name))) }
    val where = at?.point(bodies, evaluation.datums, SketchPoints.of(evaluation.sketches))
    val facing = if (face != null && plane != null) facingTies(face, plane) else emptyList()
    val unfaced = face != null && facing.isEmpty()
    if (at == null || where == null || unfaced) return null
    val ties = facing + Tie(HandleNames.LOCATION, at)
    val scope = evaluation.frames[level] ?: Transform.IDENTITY
    // Standing as a plane there would: its origin at the place, its axes the face's, or the scope's own with no face.
    val axes = plane ?: scope.let { Frame(where, it.direction(Vec3.X), it.direction(Vec3.Y)) }
    val standing = plainStanding(DatumGeometry.Plane(Frame(where, axes.x, axes.y)), scope)
    return { feature -> TiedPlace(standing.location, standing.rotation, ties.map { linked(feature, it) }) }
}

/** The ties that stand a solid on [face], lying in [plane]: its Z out of the face, its X along the face's; none where unnamed. */
private fun Session.facingTies(face: FaceKey, plane: Frame): List<Tie> {
    fun on(point: Vec3) = facePointAt(active, BodyId(face.body), face.face, point, evaluation.bodies)
    val foot = on(plane.origin) ?: return emptyList()
    val along = on(plane.origin + plane.x) ?: return emptyList()
    return listOf(Tie(listOf(HandleNames.FACING), foot), Tie(listOf(HandleNames.AIMING), along))
}

private fun Session.linked(feature: FeatureId, tie: Tie) =
    SnapLink(SnappedHandle(active, HandleOwner.Feature(feature), tie.names), tie.to, tie.offset)

/**
 * Whether [definition] is a solid drawn and swept as a new volume, as Add box, Add cylinder and Add prism make: one that
 * a click on a flat face or a point, with its tool open, stands there (SK-06).
 */
internal fun placesByPick(definition: FeatureDefinition?): Boolean =
    definition is ExtrudeFeature && definition.profile is ProfileDefinition.Drawn && definition.operation is Operation.NewBody

/**
 * The place [pick] gives [feature], a solid [placesByPick] whose tool is open: a flat face or a point (a vertex, a
 * construction point, a round edge's centre) not of its own making; null on anything else.
 */
internal fun Session.placeInputAt(feature: FeatureId, definition: FeatureDefinition, pick: Pick?): Input.Place? {
    if (!placesByPick(definition)) return null
    val body = when (pick) {
        is Pick.OnFace -> pick.key.body.takeIf { pick.key.face.surface is Plane }
        is Pick.OnEdge -> pick.key.body.takeIf { pick.key.edge.curve is Circle }
        is Pick.OnVertex -> pick.key.body
        is Pick.OnDatum -> return pick.takeIf { pick.feature != feature && evaluation.datums[pick.feature] is DatumGeometry.Point }
            ?.let(Input::Place)
        null -> return null
    }
    return body?.takeIf { BodyId(it).creator != feature && toolOf(it) == null }?.let { Input.Place(checkNotNull(pick)) }
}

/**
 * [feature] stood where [pick] says, its links set anew (SK-06): on a flat face, out of its centroid; at a point, its
 * origin moved there, still standing on the face it stands on where it does.
 */
internal fun Session.placeAt(feature: FeatureId, pick: Pick) {
    val made = part.feature(feature)
    val bodies = evaluation.bodies
    val point: Anchor? = when (pick) {
        is Pick.OnFace -> null
        is Pick.OnEdge -> centreAt(active, BodyId(pick.key.body), (pick.key.edge.curve as Circle).frame.origin, bodies)
        is Pick.OnVertex -> cornerAt(active, BodyId(pick.key.body), pick.key.vertex.position, bodies)
        is Pick.OnDatum -> Anchor.Construction(active, pick.feature)
    }
    val owner = HandleOwner.Feature(feature)
    val facing = document.snapLinks.filter { it.handle.of == owner && it.handle.names.none { name -> name in HandleNames.LOCATION } }
    val place = when {
        pick is Pick.OnFace -> standingOn(made.element, pick.key, null)?.invoke(feature)
        point == null -> null
        facing.isEmpty() -> standingOn(made.element, null, point)?.invoke(feature)
        else -> {
            val where = point.point(bodies, evaluation.datums, SketchPoints.of(evaluation.sketches)) ?: return
            val scope = evaluation.frames[made.element] ?: Transform.IDENTITY
            TiedPlace(
                Locating.lengthsWritten(scope.inverse().point(where)),
                made.rotation,
                facing + linked(feature, Tie(HandleNames.LOCATION, point)),
            )
        }
    } ?: return
    changeDocument(document.tying(active, feature, place))
}
