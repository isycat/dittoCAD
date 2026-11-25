package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Tie
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.facingWay
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.linkedPlace
import dittocad.model.evaluation.pickedGeometry
import dittocad.model.evaluation.plainStanding
import dittocad.model.evaluation.ties

/**
 * The places picked, as construction ways read them (ConstructionInputs), each named as a link names it: a vertex by
 * the faces meeting there, a straight edge at its start by the faces it parts, a flat face at its plane's origin, and
 * construction and a sketch's point by themselves. Null for a pick none names.
 */
internal class PickedPlaces(val points: List<Anchor?>, val lines: List<Anchor?>, val planes: List<Anchor?>)

internal fun Session.pickedPlaces(): PickedPlaces {
    val picks = view.selection.rows.map { it.picks }
    val bodies = evaluation.bodies
    val datums = (picks.flatMap { it.datums } + view.selection.rows.mapNotNull { (it as? Selection.Feature)?.id })
        .filter { it in evaluation.datums }.distinct()
    fun construction(kind: (DatumGeometry) -> Boolean) =
        datums.filter { evaluation.datums[it]?.let(kind) == true }.map { Anchor.Construction(active, it) }
    val vertices = picks.flatMap { it.vertices }.map { cornerAt(active, BodyId(it.body), it.vertex.position, bodies) }
    val edges = picks.flatMap { it.edges }.filter { it.edge.curve is Line }.map {
        edgePointAt(active, BodyId(it.body), it.edge.startVertex.position, AT_START, bodies)
    }
    val faces = picks.flatMap { it.faces }.filter { it.face.surface is Plane }.map {
        facePointAt(active, BodyId(it.body), it.face, (it.face.surface as Plane).frame.origin, bodies)
    }
    val sketched = view.selection.rows.filterIsInstance<Selection.SketchedPoints>().flatMap { picked ->
        picked.points.map { Anchor.Sketched(active, picked.sketch, it) }
    }
    return PickedPlaces(
        vertices + construction { it is DatumGeometry.Point } + sketched,
        edges + construction { it is DatumGeometry.Line },
        faces + construction { it is DatumGeometry.Plane },
    )
}

/**
 * The link parts each construction way placing from points, lines and planes ties what it makes with (CON-03; Model:
 * links): its location on the place it stands at, its facing along the way it runs or faces. Null where a pick is one no
 * link can name, the way then placing it by numbers alone.
 */
internal object ConstructionTies {
    fun lineThrough2(session: Session): List<Tie>? = session.pickedPlaces().points.takeIf { it.size == 2 }?.let { (a, b) ->
        ties(a, Anchor.Between(session.active, listOf(a ?: return null, b ?: return null)))
    }

    fun planeThroughLineAndPoint(session: Session): List<Tie>? = session.pickedPlaces().let { picked ->
        val line = picked.lines.singleOrNull() ?: return null
        val point = picked.points.singleOrNull() ?: return null
        ties(line, Anchor.Square(session.active, listOf(line, Anchor.Between(session.active, listOf(line, point)))))
    }

    fun planeThrough2Lines(session: Session): List<Tie>? = session.pickedPlaces().lines.takeIf { it.size == 2 }?.let { (a, b) ->
        // Lines that cross are square to it; parallel ones are, with the way from one to the other.
        val square = Anchor.Square(session.active, listOf(a ?: return null, b ?: return null))
        val apart = Anchor.Square(session.active, listOf(a, Anchor.Between(session.active, listOf(a, b))))
        val across = session.evaluation.let { square.facingWay(it.bodies, it.datums) } != null
        ties(a, if (across) square else apart)
    }

    fun planeNormalToLine(session: Session): List<Tie>? = session.pickedPlaces().let { picked ->
        ties(picked.points.singleOrNull(), picked.lines.singleOrNull())
    }

    fun planeParallelThroughPoint(session: Session): List<Tie>? = session.pickedPlaces().let { picked ->
        ties(picked.points.singleOrNull(), picked.planes.singleOrNull())
    }

    fun planeMidway(session: Session): List<Tie>? = session.pickedPlaces().planes.takeIf { it.size == 2 }?.let { (a, b) ->
        ties(Anchor.Between(session.active, listOf(a ?: return null, b ?: return null)), a)
    }

    fun lineWherePlanesMeet(session: Session): List<Tie>? = session.pickedPlaces().planes.takeIf { it.size == 2 }?.let { (a, b) ->
        Anchor.Meeting(session.active, listOf(a ?: return null, b ?: return null)).let { ties(it, it) }
    }

    fun pointWhereLineMeetsPlane(session: Session): List<Tie>? = session.pickedPlaces().let { picked ->
        val line = picked.lines.singleOrNull() ?: return null
        val plane = picked.planes.singleOrNull() ?: return null
        located(Anchor.Meeting(session.active, listOf(line, plane)))
    }

    fun pointWhere3PlanesMeet(session: Session): List<Tie>? = session.pickedPlaces().planes.takeIf { it.size == THREE }?.let { planes ->
        located(Anchor.Meeting(session.active, planes.map { it ?: return null }))
    }

    private const val THREE = 3
}

/** Located at [at] and facing along [facing]; null where either is a place no link names. */
internal fun ties(at: Anchor?, facing: Anchor?): List<Tie>? = listOf(
    Tie(listOf(HandleNames.FACING), facing ?: return null),
    Tie(HandleNames.LOCATION, at ?: return null),
)

/** Located at [at] alone. */
internal fun located(at: Anchor): List<Tie> = listOf(Tie(HandleNames.LOCATION, at))

/**
 * Construction [datum], placed by [way] from what is picked, as it is made tied to the picks: a plain plane, line or
 * point standing where [datum] does by its own location and rotation, at the level a new one is made at, with the link
 * parts [Way.ties] gives, or for one that finds its own place on the model, the parts that find it there ([ties]). Null
 * where neither ties it, or where it is not placed now.
 */
internal fun Session.tiedMade(way: Way, datum: Datum): Pair<ConstructionFeature, (FeatureId) -> TiedPlace>? {
    val geometry = pickedGeometry(datum) ?: linkedPlace(datum, evaluation.bodies, evaluation.parameters.inScope) ?: return null
    val ties = way.ties?.invoke(this) ?: datum.ties(active, geometry, evaluation.bodies) ?: return null
    val level = part.levelFor(ConstructionFeature(datum), view.editing, evaluation)
    val standing = plainStanding(geometry, evaluation.frames[level] ?: Transform.IDENTITY)
    return ConstructionFeature(standing.datum) to { feature ->
        TiedPlace(
            standing.location,
            standing.rotation,
            ties.map { SnapLink(SnappedHandle(active, HandleOwner.Feature(feature), it.names), it.to, it.offset) },
        )
    }
}

/** Where a tied construction stands, its own [location] and [rotation], and the [links] holding it. */
class TiedPlace internal constructor(val location: List<String>, val rotation: List<String>, val links: List<SnapLink>)

/** This document with [feature] of part [part] standing as [place] says and tied by its links, any it had before taken off. */
internal fun Document.tying(part: PartId, feature: FeatureId, place: TiedPlace): Document =
    updatingPart(part) { it.updating(feature) { made -> made.copy(location = place.location, rotation = place.rotation) } }
        .let { it.copy(snapLinks = it.snapLinks.filterNot { link -> link.handle.of == HandleOwner.Feature(feature) } + place.links) }

// How near a vertex picked must be to the start of the edge it names.
private const val AT_START = 1e-6
