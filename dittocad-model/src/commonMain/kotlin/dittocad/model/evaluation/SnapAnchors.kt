package dittocad.model.evaluation

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.SketchPlane
import dittocad.model.document.constructionRead
import dittocad.model.document.locationHolderOf
import dittocad.model.document.sketchesRead
import kotlin.math.abs

/**
 * The features [this] anchor reads: each that made a face it is named by, each that split one where the place depends on
 * the split ([whole]), and the creators of their bodies.
 */
fun Anchor.reads(): Set<FeatureId> =
    whole().faces.flatMap { featuresIn(FaceReference(it.made)) + it.body.creator }.toSet() + constructionRead + sketchesRead

/**
 * The faces [this] anchor reads the whole shape of, as the features made before what it holds leave them: a centroid's,
 * which every cut or addition to a face moves, where a corner or a point on a face lies where surfaces alone put it.
 */
val Anchor.shapesRead: List<FaceLink> get() = when (this) {
    is Anchor.Centroid -> of
    is Anchor.Between -> ends.flatMap { it.shapesRead }
    is Anchor.Meeting -> places.flatMap { it.shapesRead }
    is Anchor.Square -> places.flatMap { it.shapesRead }
    is Anchor.Turned -> from.shapesRead + about.shapesRead
    else -> emptyList()
}

/**
 * [this] place named by whole faces where their surfaces alone find it: a corner, a round's centre and a point on a face
 * lie where surfaces meet or pass, and a cut that splits a face leaves its surface as it was, so such a place reads no
 * cut that split a face it lies on. A cut that makes the place has a face of its own among those it is named by. A point
 * along an edge keeps the pieces it names: where it lies along the edge changes with what trims it. Where two pieces of
 * one face name it, it stays as it is.
 */
fun Anchor.whole(): Anchor = when (this) {
    is Anchor.Corner -> faces.wholeOrNull()?.let { copy(faces = it) } ?: this
    is Anchor.Centre -> faces.wholeOrNull()?.let { copy(faces = it) } ?: this
    is Anchor.OnFace -> copy(face = face.whole())
    is Anchor.OnEdge, is Anchor.OnPlane, is Anchor.Construction, is Anchor.Centroid, is Anchor.Sketched -> this
    is Anchor.Between -> copy(ends = ends.map { it.whole() })
    is Anchor.Meeting -> copy(places = places.map { it.whole() })
    is Anchor.Square -> copy(places = places.map { it.whole() })
    is Anchor.Turned -> copy(from = from.whole(), about = about.whole())
}

/** The document with each place a link made by snapping, or construction geometry, reaches named as [whole] names it. */
fun Document.placesWhole(): Document = copy(
    snapLinks = snapLinks.map { it.copy(to = it.to.whole()) },
    parts = parts.map { part ->
        part.copy(
            features = part.features.map { feature ->
                (feature.definition as? ConstructionFeature)?.let { construction ->
                    construction.datum.placesWhole()?.let { feature.copy(definition = construction.copy(datum = it)) }
                } ?: feature
            },
        )
    },
)

private fun Datum.placesWhole(): Datum? = when (this) {
    is Datum.Between -> copy(ends = ends.map { it.whole() })
    is Datum.Through -> copy(places = places.map { it.whole() })
    else -> null
}

/** [this] place named by whole faces, as [whole] names it, where it is found at the same point among [bodies]. */
private inline fun <reified A : Anchor> A.wholeWhereSame(bodies: Map<BodyId, Body>): A {
    val whole = whole() as? A ?: return this
    if (whole == this) return this
    // A face split in pieces is named by the piece picked: an edit can move one piece alone (report 133).
    if (whole.faces.any { it.faces(bodies).size > 1 }) return this
    val at = point(bodies) ?: return this
    return whole.takeIf { found -> found.point(bodies)?.let { (it - at).length <= ON } == true } ?: this
}

private fun FaceLink.whole() = FaceLink(body, baseOf(FaceName(made)).value)

private fun List<FaceLink>.wholeOrNull(): List<FaceLink>? = map { it.whole() }.distinct().takeIf { it.size == size }

/**
 * What each feature of part [part] reads through the links made by snapping that hold its numbers, or its element's
 * place: what the place each reaches reads, in the same part. A link is a dependency like any other (owner, report
 * 315): what it reaches comes first, and a link that would read what reads it is a cycle.
 */
fun Document.linkReads(part: PartId): Map<FeatureId, Set<FeatureId>> {
    val within = partsById[part] ?: return emptyMap()
    return snapLinks.filter { it.handle.part == part && it.to.part == part }.flatMap { link ->
        val reads = link.to.reads()
        when (val owner = link.handle.of) {
            is HandleOwner.Feature -> listOf(owner.feature)
            // An element waits for what any feature within it reads outside it.
            is HandleOwner.Element -> within.within(owner.element).let { inside -> within.features.filter { it.element in inside } }
                .map { it.id }
            // A face's place waits as what holds it.
            is HandleOwner.Face -> listOfNotNull(within.locationHolderOf(owner.face, owner.body)?.id)
            HandleOwner.Part -> emptyList()
        }.map { it to reads }
    }.groupBy({ it.first }, { it.second }).mapValues { (_, all) -> all.flatten().toSet() }
}

/**
 * Where [this] anchor is among [bodies] and construction geometry [datums] now; null while what it names is not there.
 * A place on a volume its motion carries into the part is found where its solid stands, and only the point carried out.
 */
fun Anchor.point(
    bodies: Map<BodyId, Body>,
    datums: Map<FeatureId, DatumGeometry> = emptyMap(),
    points: SketchPoints = SketchPoints.NONE,
): Vec3? = standing(bodies).let { standing ->
    if (standing ==
        null
    ) {
        pointAmong(bodies, datums, points)
    } else {
        standing.anchor.pointAmong(standing.solids, datums, points)?.let(standing.own::point)
    }
}

private fun Anchor.pointAmong(bodies: Map<BodyId, Body>, datums: Map<FeatureId, DatumGeometry>, points: SketchPoints): Vec3? = when (this) {
    is Anchor.Corner -> cornersOf(faces, bodies).minByOrNull { (it - near.vec()).length } ?: planesMeet(faces, bodies)
    is Anchor.OnEdge -> edgesOf(faces, bodies).minByOrNull {
        it.distanceTo(near.vec())
    }?.let { it.curve.point(it.start + (it.end - it.start) * along) }
    is Anchor.Centre -> edgesOf(faces, bodies).mapNotNull { (it.curve as? Circle)?.frame?.origin }.minByOrNull { (it - near.vec()).length }
    is Anchor.OnFace -> face.faces(bodies).firstOrNull()?.surface?.point(Vec2(at[0], at[1]))
    is Anchor.OnPlane -> at.vec()
    is Anchor.Construction, is Anchor.Between, is Anchor.Centroid, is Anchor.Meeting, is Anchor.Square, is Anchor.Sketched,
    is Anchor.Turned,
    ->
        carrier(bodies, datums, points)?.at
}

/**
 * The centre [point] of a circle or arc edge of [body], among [bodies] of part [part], named by the two faces the edge
 * parts; null where no round edge of two faces has its centre there.
 */
fun centreAt(part: PartId, body: BodyId, point: Vec3, bodies: Map<BodyId, Body>): Anchor.Centre? {
    // Looked for where the solid stands, the point carried there; the anchor keeps the point it was handed.
    val (found, own) = bodies.standingOf(body) ?: return null
    val at = own?.inverse()?.point(point) ?: point
    return found.edges.filter { edge -> (edge.curve as? Circle)?.let { (it.frame.origin - at).length <= ON } == true }
        .firstNotNullOfOrNull { edge ->
            found.facesOn(edge).map { linkTo(body, it.name) }.distinct().takeIf {
                it.size ==
                    PARTED
            }
        }
        ?.let { Anchor.Centre(part, it, point.list()).wholeWhereSame(bodies) }
}

/**
 * The corner of [body] at [point], among [bodies] of part [part], named by every face meeting there; where a cut took
 * the corner away, by the flat faces whose planes still meet there. Null where none is there.
 */
fun cornerAt(part: PartId, body: BodyId, point: Vec3, bodies: Map<BodyId, Body>): Anchor.Corner? {
    val (found, own) = bodies.standingOf(body) ?: return null
    val at = own?.inverse()?.point(point) ?: point
    // A point carried back by a motion lands within the kernel's resolution of the corner, not on it exactly.
    val meets = { face: Face -> if (own == null) at in cornersOf(face) else cornersOf(face).any { (it - at).length <= ON } }
    val meeting = found.faces.filter(meets).takeIf { it.size >= MEETING }
        ?: found.faces.filter { face -> face.surface is Plane && abs(face.surface.signedDistance(at)) <= ON }
    return Anchor.Corner(part, meeting.map { linkTo(body, it.name) }.distinct(), point.list())
        .takeIf { anchor -> anchor.faces.size >= MEETING && anchor.point(bodies)?.let { (it - point).length <= ON } == true }
        ?.wholeWhereSame(bodies)
}

/**
 * The point of [body]'s edge nearest [point], among [bodies] of part [part], named by the two faces it parts and how far
 * along it is; null where no edge of two faces is within [near] of it.
 */
fun edgePointAt(part: PartId, body: BodyId, point: Vec3, near: Double, bodies: Map<BodyId, Body>): Anchor.OnEdge? {
    val (found, own) = bodies.standingOf(body) ?: return null
    val at = own?.inverse()?.point(point) ?: point
    val edge = found.edges.minByOrNull { it.distanceTo(at) }?.takeIf { it.distanceTo(at) <= near } ?: return null
    val faces = found.facesOn(edge).map { linkTo(body, it.name) }.distinct().takeIf { it.size == PARTED } ?: return null
    val along = (edge.parameterOf(at) - edge.start) / (edge.end - edge.start)
    return Anchor.OnEdge(part, faces, along, point.list())
}

/**
 * The point [point] of face [face] of [body], among [bodies] of part [part]; null where the face is not there. Its
 * parameters are read on the face where its solid stands, the point carried there.
 */
fun facePointAt(part: PartId, body: BodyId, face: Face, point: Vec3, bodies: Map<BodyId, Body>): Anchor.OnFace? {
    val link = linkTo(body, face.name)
    val (solid, own) = bodies.standingOf(body) ?: return null
    val standing = link.faces(mapOf(body to solid)).firstOrNull()?.takeIf { it.name == face.name } ?: return null
    val at = standing.surface.parameters(own?.inverse()?.point(point) ?: point)
    return Anchor.OnFace(part, link, listOf(at.x, at.y)).wholeWhereSame(bodies)
}

/** The point [point] on principal plane [plane], in part [part]. */
fun planePointAt(part: PartId, plane: SketchPlane, point: Vec3): Anchor.OnPlane = Anchor.OnPlane(part, plane, point.list())

private fun Vec3.list() = listOf(x, y, z)

private fun List<Double>.vec() = Vec3(this[0], this[1], this[2])

/**
 * Where the planes of the first three of [links]'s flat faces that meet at one point do: a corner a later cut took away
 * is still where its faces' planes meet. Null where no three flat ones meet at a point.
 */
private fun planesMeet(links: List<FaceLink>, bodies: Map<BodyId, Body>): Vec3? {
    val planes = links.mapNotNull { link -> (link.faces(bodies).firstOrNull()?.surface as? Plane)?.frame }
    fun meet(a: Frame, b: Frame, c: Frame): Vec3? {
        val across = a.z dot (b.z cross c.z)
        return if (abs(across) < SQUARE_ENOUGH) {
            null
        } else {
            ((b.z cross c.z) * (a.z dot a.origin) + (c.z cross a.z) * (b.z dot b.origin) + (a.z cross b.z) * (c.z dot c.origin)) / across
        }
    }
    return planes.indices.asSequence().flatMap { i ->
        (i + 1 until planes.size).asSequence().flatMap { j -> (j + 1 until planes.size).asSequence().map { k -> Triple(i, j, k) } }
    }.firstNotNullOfOrNull { (i, j, k) -> meet(planes[i], planes[j], planes[k]) }
}

private fun cornersOf(face: Face): Set<Vec3> = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.toSet()

/** The corners every one of [links]'s faces meets at. */
private fun cornersOf(links: List<FaceLink>, bodies: Map<BodyId, Body>): List<Vec3> = links.map { link ->
    link.faces(bodies).flatMap { cornersOf(it) }.toSet()
}.reduceOrNull { shared, next -> shared intersect next }.orEmpty().toList()

// A corner is where two faces meet at least, as a circle's one vertex is; an edge parts two faces.
private const val MEETING = 2
internal const val PARTED = 2

// How near a plane a point lies to be on it: the kernel's own resolution.
private val ON = Tolerance.DEFAULT.linear

// Three planes whose normals' triple product is below this are taken as meeting along a line, not at a point.
private const val SQUARE_ENOUGH = 1e-9
