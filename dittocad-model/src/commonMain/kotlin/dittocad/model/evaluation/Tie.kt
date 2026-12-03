package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.HandleNames
import dittocad.model.document.PLANE_PLACES
import dittocad.model.document.PartId
import dittocad.model.document.SketchPlane
import kotlin.math.abs

/**
 * One link part construction is tied with: the attribute it holds, by its handle [names], tied [to] a place, [offset]
 * off it where one is given (an angle about a line, a distance out from a face).
 */
class Tie(val names: List<String>, val to: Anchor, val offset: String = "")

/**
 * The link parts that hold construction [datum] of part [part] where it finds its own place, as a plain plane, line or
 * point standing at [geometry] is held there (CON-08; Model: links, one link mechanism): a plane on a face facing it, at
 * its point and its offset out from it, its x axis along the face's; a line on a round face's axis facing along it and
 * through it; a point at a place, midway between two or at a centroid there; a line or a plane through places facing as
 * they lie and at the first. Among [bodies] as placed now. Null for construction placed by its own numbers, and for a
 * variant whose place no link names yet: a point part way along or among three places or more, a ray on an axis, an
 * axis of a face not a cylinder.
 */
fun Datum.ties(part: PartId, geometry: DatumGeometry, bodies: Map<BodyId, Body>): List<Tie>? = when (this) {
    is Datum.OnFace -> onFaceTies(part, this, geometry as? DatumGeometry.Plane ?: return null, bodies)
    is Datum.OnAxis -> onAxisTies(part, this, bodies)
    is Datum.Between -> when {
        along != null -> null
        ends.size == 1 -> listOf(Tie(HandleNames.LOCATION, ends.single()))
        ends.size == 2 -> listOf(Tie(HandleNames.LOCATION, Anchor.Between(part, ends)))
        else -> null
    }
    is Datum.Centroid -> listOf(Tie(HandleNames.LOCATION, Anchor.Centroid(part, faces)))
    is Datum.Through -> throughTies(part, this)
    else -> frozenTies(this)
}

/**
 * A plane or a line made in numbers from nothing stands as a plain one, held by nothing; null for one written with a
 * parameter, and for one read from a face or a plane.
 */
private fun frozenTies(datum: Datum): List<Tie>? = when (datum) {
    is Datum.FixedLine -> emptyList<Tie>().takeIf { datum.from == null }
    is Datum.Fixed -> emptyList<Tie>().takeIf { datum.plane.from == null && datum.origin.all { plainLength(it) != null } }
    else -> null
}

private fun onFaceTies(part: PartId, datum: Datum.OnFace, plane: DatumGeometry.Plane, bodies: Map<BodyId, Body>): List<Tie>? {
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

private fun onAxisTies(part: PartId, datum: Datum.OnAxis, bodies: Map<BodyId, Body>): List<Tie>? {
    if (datum.runs != Direction.BOTH) return null
    val standing = datum.link.firstStanding(bodies) ?: return null
    val cylinder = standing.face.surface as? Cylinder ?: return null
    val axis = Anchor.OnFace(part, datum.link, listOf(0.0, 0.0))
    // Through the axis where it crosses the model's plane most square to it, which moves with the axis.
    val way = standing.on.direction(cylinder.frame.z).normalized()
    val plane = PRINCIPAL.minBy { (normal, _) -> 1 - abs(normal dot way) }.second
    val crossing = Anchor.Meeting(part, listOf(axis, Anchor.OnPlane(part, plane, listOf(0.0, 0.0, 0.0))))
    return listOf(Tie(listOf(HandleNames.FACING), axis), Tie(HandleNames.LOCATION.take(2), crossing))
}

private fun throughTies(part: PartId, datum: Datum.Through): List<Tie>? {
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

// The model's planes, each by its normal.
private val PRINCIPAL = listOf(Vec3.Z to SketchPlane.XY, Vec3.Y to SketchPlane.XZ, Vec3.X to SketchPlane.YZ)
