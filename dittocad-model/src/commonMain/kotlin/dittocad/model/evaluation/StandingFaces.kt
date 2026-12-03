package dittocad.model.evaluation

import dittocad.kernel.check.areaMoments
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.BodyId
import dittocad.model.document.FaceLink

/*
 * Reading faces by name where each solid stands (PERF-44): a reader that finds a face, an edge or an axis by the names
 * faces carry reads it off the volume's one solid where it stands and carries only its answer into the part by the
 * volume's motion. Names, sizes and how faces meet are the same in either frame, so nothing is laid out to find them.
 */

/** A solid behind body [id] where it stands, and [own], the motion carrying it into the part: null where it stands there. */
class StandingSolid(val id: BodyId, val solid: Body, val own: Transform?) {
    /** [point], read off [solid], where it is in the part. */
    fun point(point: Vec3): Vec3 = own?.point(point) ?: point

    /** [direction], read off [solid], as it points in the part. */
    fun direction(direction: Vec3): Vec3 = own?.direction(direction) ?: direction

    /** [point], in the part, where it is beside [solid] where that stands. */
    fun back(point: Vec3): Vec3 = own?.inverse()?.point(point) ?: point

    /** [direction], in the part, as it points beside [solid] where that stands. */
    fun backAlong(direction: Vec3): Vec3 = own?.inverse()?.direction(direction) ?: direction

    /** [line], read off [solid], where it lies in the part. */
    fun line(line: Line): Line = own?.let { Line(it.point(line.origin), it.direction(line.direction)) } ?: line

    /**
     * A plane's [frame], read off [solid], where it lies in the part: its normal ([Frame.z]) carried as a direction is,
     * so under a mirror its y turns round instead and the plane faces as the face does.
     */
    fun plane(frame: Frame): Frame = own?.let(frame::transformedKeepingZ) ?: frame

    /** Whether its motion reflects: the solid is read as its mirror image. */
    val reflects: Boolean get() = own?.reflects == true

    /** [made], made where this solid stands, kept under its motion. */
    fun volume(made: Body): Volume = Volume.of(made, own)
}

/**
 * The solid behind each of these bodies where it stands, in their order, with the motion that carries it into the part:
 * each body itself, standing there, where they know no volumes. Nothing is laid out to list them.
 */
internal fun Map<BodyId, Body>.standingSolids(): List<StandingSolid> = (this as? VolumesBehind)?.volumes?.map { (id, volume) ->
    volume.standingAs(id)
} ?: map { (id, body) -> StandingSolid(id, body, null) }

/**
 * The solid behind body [id] of these where it stands, with its motion into the part; null where it is not there. Where
 * these know no volumes, the body itself, standing in the part.
 */
fun Map<BodyId, Body>.standingSolid(id: BodyId): StandingSolid? = volumeOf(id)?.standingAs(id)

/** This volume's solid where it stands, as body [id], with its motion into the part. */
@OptIn(RawPlacing::class)
fun Volume.standingAs(id: BodyId): StandingSolid = StandingSolid(id, solid, own)

/** The first answer [find] gives off a solid among these where it stands, carried into the part by [carry]. */
internal inline fun <T : Any> Map<BodyId, Body>.foundStanding(find: (Body) -> T?, carry: StandingSolid.(T) -> T): T? {
    for (standing in standingSolids()) {
        val found = find(standing.solid) ?: continue
        return standing.carry(found)
    }
    return null
}

/** A face found where its solid stands: [face] of [on]'s solid. */
class StandingFace(val face: Face, val on: StandingSolid) {
    /** The middle of the face's corners, in the part. */
    val middle: Vec3 get() = on.point(middleOf(face))

    /** The face's normal at its corners' middle, in the part. */
    val normal: Vec3 get() = on.direction(face.normalAt(middleOf(face)))
}

/**
 * The faces of the link's body it names ([FaceLink.faces]), read where its solid stands, and that solid; null where the
 * body is not there.
 */
internal fun FaceLink.facesStanding(bodies: Map<BodyId, Body>): Pair<List<Face>, StandingSolid>? {
    val standing = bodies.standingSolid(body) ?: return null
    return faces(mapOf(body to standing.solid)) to standing
}

/** The first face the link names ([FaceLink.faces]), read where its solid stands; null where there is none. */
fun FaceLink.firstStanding(bodies: Map<BodyId, Body>): StandingFace? =
    facesStanding(bodies)?.let { (faces, on) -> faces.firstOrNull()?.let { StandingFace(it, on) } }

/**
 * The centroid in the part of the faces [links] name taken together, by area, each in all its pieces, each read where its
 * solid stands and its moment carried by that solid's motion; null where one names none or they bound no area.
 */
internal fun centroidStanding(links: List<FaceLink>, bodies: Map<BodyId, Body>): Vec3? {
    var area = 0.0
    var moment = Vec3.ZERO
    for (link in links) {
        val (faces, on) = link.facesStanding(bodies)?.takeIf { it.first.isNotEmpty() } ?: return null
        for (face in faces) {
            val (own, ownMoment) = face.areaMoments()
            if (own == 0.0) continue
            area += own
            moment += on.point(ownMoment / own) * own
        }
    }
    return if (area <= 0.0) null else moment / area
}
