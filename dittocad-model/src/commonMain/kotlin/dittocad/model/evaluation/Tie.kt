package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionPick
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.PLANE_PLACES
import dittocad.model.document.PartId
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle

/**
 * One link part construction is tied with: the attribute it holds, by its handle [names], tied [to] a place, [offset]
 * off it where one is given (an angle about a line, a distance out from a face).
 */
class Tie(val names: List<String>, val to: Anchor, val offset: String = "") {
    fun holding(part: PartId, feature: FeatureId) = SnapLink(SnappedHandle(part, HandleOwner.Feature(feature), names), to, offset)
}

/**
 * The link parts that hold construction [datum] of part [part] where it finds its own place, as a plain plane, line or
 * point standing at [geometry] is held there (CON-08; Model: links, one link mechanism): a plane on a face facing it, at
 * its point and its offset out from it, its x axis along the face's; a line on a round face's axis facing along it and
 * through it; a point at a place, midway between two or at a centroid there; a line or a plane through places facing as
 * they lie and at the first. Null when the picks no longer place it.
 */
fun ConstructionPick.ties(part: PartId, geometry: DatumGeometry, bodies: Map<BodyId, Body>): List<Tie>? = when (this) {
    is ConstructionPick.OnFace -> onFaceTies(part, this, geometry as? DatumGeometry.Plane ?: return null, bodies)
    is ConstructionPick.OnAxis -> {
        val axis = Anchor.OnFace(part, link, emptyList(), axis = true)
        listOf(Tie(listOf(HandleNames.FACING), axis), Tie(HandleNames.LOCATION, axis))
    }
    is ConstructionPick.Between -> {
        val at = ends.reduceIndexedOrNull { index, centre, next ->
            Anchor.Between(part, listOf(centre, next), 1.0 / (index + 1))
        } ?: return null
        listOf(Tie(HandleNames.LOCATION, at, along.orEmpty()))
    }
    is ConstructionPick.Centroid -> listOf(Tie(HandleNames.LOCATION, Anchor.Centroid(part, faces)))
    is ConstructionPick.Through -> throughTies(part, this)
    is ConstructionPick.AtAngle -> if (pickedGeometry(this) == null) angleTies(part) else emptyList()
    else -> emptyList()
}

private fun ConstructionPick.AtAngle.angleTies(part: PartId): List<Tie> {
    val zero = atAngleFrame(this, 0.0)
    fun at(point: Vec3) = planePointAt(part, SketchPlane.XY, point)
    fun way(direction: Vec3) = Anchor.Between(part, listOf(at(zero.origin), at(zero.origin + direction)), 0.0)
    val turned = Anchor.Turned(part, way(if (line) zero.y else zero.z), way(zero.x))
    return listOfNotNull(
        Tie(listOf(HandleNames.FACING), turned, angle),
        if (line) null else Tie(listOf(HandleNames.AIMING), at(zero.origin + zero.x)),
    )
}

private fun onFaceTies(part: PartId, datum: ConstructionPick.OnFace, plane: DatumGeometry.Plane, bodies: Map<BodyId, Body>): List<Tie>? {
    // Across the face it is placed by plain lengths, which a place on the face keeps; its offset out stays as written.
    if (datum.origin.take(2).any { plainLength(it) == null }) return null
    // The face read where its solid stands; the plane's points carried there to find where on it they lie.
    val standing = datum.link.firstStanding(bodies) ?: return null
    val surface = standing.face.surface as? Plane ?: return null
    val frame = plane.frame
    val normal = frame.z.normalized()
    val foot = frame.origin - normal * (normal dot (frame.origin - standing.on.point(surface.frame.origin)))
    fun on(point: Vec3) = surface.parameters(standing.on.back(point)).let { Anchor.OnFace(part, datum.link, listOf(it.x, it.y)) }
    val at = on(foot)
    return listOf(
        Tie(listOf(HandleNames.FACING), at),
        Tie(listOf(HandleNames.AIMING), on(foot + frame.x.normalized())),
        Tie(HandleNames.LOCATION.take(2), at),
        Tie(listOf(HandleNames.LOCATION[2]), at, datum.origin[2]),
    )
}

private fun throughTies(part: PartId, datum: ConstructionPick.Through): List<Tie>? {
    val first = datum.places.firstOrNull() ?: return null
    val along = { to: Anchor -> Anchor.Between(part, listOf(first, to)) }
    return when (datum.places.size) {
        2 -> listOf(Tie(listOf(HandleNames.FACING), along(datum.places[1])), Tie(HandleNames.LOCATION, first))
        PLANE_PLACES -> listOf(
            Tie(listOf(HandleNames.FACING), Anchor.Square(part, listOf(along(datum.places[1]), along(datum.places[2])))),
            Tie(listOf(HandleNames.AIMING), datum.places[1]),
            Tie(HandleNames.LOCATION, first),
        )
        else -> null
    }
}

/** [written] as millimetres where it is a plain length, no parameter in it; null otherwise. */
private fun plainLength(written: String): Double? =
    evaluateExpression(written.trim(), emptyMap()).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value
