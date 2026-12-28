package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Tie
import dittocad.model.evaluation.facingWay
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.linkedPlace
import dittocad.model.evaluation.pickedGeometry
import dittocad.model.evaluation.standingIn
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
    val vertices = picks.flatMap { it.vertices }.map { it.anchor(active, bodies.laidOutView()) }
    val edges = picks.flatMap { it.edges }.filter { it.isAlong(Line::class) }.map { it.startAnchor(active, bodies.laidOutView()) }
    val faces = picks.flatMap { it.faces }.filter { it.isOn(Plane::class) }.map { it.originAnchor(active, bodies.laidOutView()) }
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
        val across = session.evaluation.let { square.facingWay(it.bodies.laidOutView(), it.datums) } != null
        ties(a, if (across) square else apart)
    }

    fun planeNormalToLine(session: Session): List<Tie>? = session.pickedPlaces().let { picked ->
        ties(picked.points.singleOrNull(), picked.lines.singleOrNull())
    }

    fun planeParallelThroughPoint(session: Session): List<Tie>? = session.pickedPlaces().let { picked ->
        ties(picked.points.singleOrNull(), picked.planes.singleOrNull())
    }

    fun planeMidway(session: Session): List<Tie>? = halfway(session)?.let { ties(it, it) }

    /**
     * The place halfway between the two planes picked: between two faces that share an edge, the one that halves the
     * corner they make; between any others, the one halving the smaller angle between them.
     */
    fun halfway(session: Session): Anchor.Halfway? = session.pickedPlaces().planes.takeIf { it.size == 2 }?.let { (a, b) ->
        val places = listOf(a ?: return null, b ?: return null)
        val (one, other) = places.map { place ->
            session.evaluation.let { place.facingWay(it.bodies.laidOutView(), it.datums) } ?: return null
        }
        Anchor.Halfway(session.active, places, opposed = (one dot other) < 0.0 || session.facesPickedMeet())
    }

    private fun Session.facesPickedMeet(): Boolean {
        val faces = view.selection.rows.flatMap { it.picks.faces }
        val solid = faces.map { it.body }.distinct().singleOrNull()?.let { evaluation.bodies[BodyId(it)]?.solid } ?: return false
        val names = faces.mapTo(LinkedHashSet()) { it.name }
        return names.size == 2 && solid.edges.any { edge -> solid.facesOn(edge).mapTo(LinkedHashSet()) { it.name } == names }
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
internal fun Session.tiedMade(
    datum: ConstructionPick,
    way: Way? = null,
    cutting: Cutting? = null,
    level: ElementId? = view.editing,
): Pair<ConstructionFeature, (FeatureId) -> TiedPlace>? {
    val bodies = evaluation.bodies.laidOutView()
    val geometry = pickedGeometry(datum) ?: linkedPlace(datum, bodies, evaluation.parameters.inScope)
    val scope = if (cutting == null) level else part.levelFor(ConstructionFeature(Datum.Plane(), cutting), level, evaluation)
    val standing = datum.standingIn(evaluation.frames[scope] ?: Transform.IDENTITY, geometry) ?: return null
    val ties = way?.ties?.invoke(this) ?: if (geometry == null) emptyList() else datum.ties(active, geometry, bodies) ?: return null
    return ConstructionFeature(standing.datum, cutting) to { feature ->
        TiedPlace(standing.location, standing.rotation, ties.map { it.holding(active, feature) })
    }
}

internal fun Session.addConstruction(base: String, pick: ConstructionPick, way: Way? = null, cutting: Cutting? = null): FeatureId? {
    val (made, tied) = tiedMade(pick, way, cutting) ?: run {
        view.announce(way?.needs ?: base)
        return null
    }
    return add(base, made, tied = tied)
}

/** Where a tied construction stands, its own [location] and [rotation], and the [links] holding it. */
class TiedPlace internal constructor(val location: List<String>, val rotation: List<String>, val links: List<SnapLink>)

/** This document with [feature] of part [part] standing as [place] says and tied by its links, any it had before taken off. */
internal fun Document.tying(part: PartId, feature: FeatureId, place: TiedPlace): Document =
    updatingPart(part) { it.updating(feature) { made -> made.copy(location = place.location, rotation = place.rotation) } }
        .let { document ->
            val kept = document.snapLinks.filterNot { it.handle.part == part && it.handle.of == HandleOwner.Feature(feature) }
            place.links.fold(document.copy(snapLinks = kept), Document::linkingSnap)
        }
