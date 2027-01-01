package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImageFeature
import dittocad.model.document.Located
import dittocad.model.document.PartId
import dittocad.model.document.standsAsMade
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.OwnMotion
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.middleMadeBy
import dittocad.model.evaluation.middleMadeWithin
import dittocad.model.evaluation.motionIn
import kotlin.math.abs

/**
 * Where [mover] stands as the view draws it, in [document]: what carries what it holds from its own coordinates to the
 * view's, those of the part being edited. Its handle stands where this takes its origin.
 */
internal fun Session.placeOf(mover: Mover, document: Document = this.document): Transform {
    val values = evaluation.parameters.inScope
    return when (mover) {
        is Mover.Part -> partsSeenFrom(document).inverse() after Joining.placementOf(document, mover.part)
        is Mover.Face -> facePlaceOf(mover, document)
        is Mover.Element, is Mover.Volume -> view.placesKept.of(document, active, values).place(mover) {
            val part = document.partsById[active] ?: return@place Transform.IDENTITY
            val thing = locatedOf(document, mover) ?: return@place Transform.IDENTITY
            Locating.frameOf(part, holderOf(document, mover), values) after Locating.transformOf(thing, values)
        }
    }
}

/**
 * Where the view sees the parts from in [document] ([viewFrame]): the world's, looked at whole; else where the part
 * opened stands. A part's place in the view's coordinates is found through it and written back through it, the same both
 * ways.
 */
private fun Session.partsSeenFrom(document: Document): Transform =
    if (view.inPart) Joining.placementOf(document, seenAs) else Transform.IDENTITY

/**
 * Where each element and volume stands, and how each feature's own place carries what it makes, as found for one
 * document, part worked in and parameters: found once for those, never again each frame the view turns. Every size
 * and handle of a feature picked read its place and its holders' anew each frame, each expression of them read and
 * worked out again (the RC buggy's chamfer edited while turning, 5 MB of its 18, 2026-11-20).
 */
internal class PlacesKept {
    private var document: Document? = null
    private var active: String? = null
    private var values: Map<String, Quantity>? = null
    private val places = HashMap<Mover, Transform>()

    // By the feature's id's text: as an id, it was boxed to ask.
    private val motions = HashMap<String, OwnMotion?>()

    /** How many places and motions have been found rather than kept. */
    var found = 0L
        private set

    /** This, kept for [document], its part [active] worked in and [values], and emptied for others. */
    fun of(document: Document, active: PartId, values: Map<String, Quantity>): PlacesKept {
        if (document !== this.document || active.value != this.active || values !== this.values) {
            places.clear()
            motions.clear()
            this.document = document
            this.active = active.value
            this.values = values
        }
        return this
    }

    fun place(mover: Mover, find: () -> Transform): Transform = places[mover] ?: find().also {
        found++
        places[mover] = it
    }

    fun motion(feature: FeatureId, find: () -> OwnMotion?): OwnMotion? {
        if (feature.value in motions) return motions[feature.value]
        return find().also {
            found++
            motions[feature.value] = it
        }
    }
}

/** Where [mover]'s handle stands in the view: its own origin, carried where it stands. */
internal fun Session.handleOf(mover: Mover): Vec3 = placeOf(mover).point(originOf(mover))

/**
 * [mover]'s own origin, in its own coordinates; a part's is its own zero. One standing as it was made has its origin at
 * its middle, where its handle stands, until it is moved or given one.
 */
internal fun Session.originOf(mover: Mover, document: Document = this.document): Vec3 {
    if (mover is Mover.Face) return faceOriginOf(mover)
    val thing = locatedOf(document, mover) ?: return Vec3.ZERO
    constructionPointOf(thing)?.let { return it }
    if (thing.standsAsMade) middleOf(mover)?.let { return placeOf(mover, document).inverse().point(it) }
    return Locating.vectorOf(thing.origin, Dimension.LENGTH, evaluation.parameters.inScope)
}

/**
 * The point an image or construction [thing] is drawn at by its own numbers, in its own coordinates, which is its origin:
 * what moves it moves that. Null for anything else, and for construction with no such point ([originOf]).
 */
private fun Session.constructionPointOf(thing: Located): Vec3? = (thing as? Feature)?.definition
    ?.let { (it as? ImageFeature)?.origin ?: (it as? ConstructionFeature)?.let(::originOf) }
    ?.let { Locating.vectorOf(it, Dimension.LENGTH, evaluation.parameters.inScope) }

/** The element or volume [mover] is, in [document]'s part being edited; null for a part, or one not there. */
internal fun Session.locatedOf(document: Document, mover: Mover): Located? {
    val part = document.partsById[active] ?: return null
    return when (mover) {
        is Mover.Element -> part.elementsById[mover.element]
        is Mover.Volume -> part.featureOrNull(mover.feature)
        is Mover.Part, is Mover.Face -> null
    }
}

/**
 * How [feature]'s reflection, its growth and its own location and rotation carry what it makes, in the part's
 * coordinates, as the run places it and solves the links holding its sizes ([motionIn]); null where its mirror plane is
 * not there or its scale is no number.
 */
internal fun Session.ownMotionOf(feature: FeatureId): OwnMotion? =
    view.placesKept.of(document, active, evaluation.parameters.inScope).motion(feature) {
        val made = part.featureOrNull(feature) ?: return@motion null
        val values = evaluation.parameters.inScope
        made.motionIn(Locating.frameOf(part, made.element, values), values, evaluation.bodies.laidOutView(), evaluation.datums)
    }

/**
 * The element whose place [mover] stands in, in the part being worked in as [locatedOf] finds it, null for the part
 * itself. Ids are a part's own, so every part may have the same one: only that part is asked (the RC buggy's 642 were
 * searched for it, each drag handle on each frame of a turning view).
 */
private fun Session.holderOf(document: Document, mover: Mover): ElementId? = when (val thing = locatedOf(document, mover)) {
    is dittocad.model.document.Element -> thing.parent
    is Feature -> thing.element
    else -> null
}

/**
 * [document] with each of [movers] moved by [motion], given in the view's coordinates: its location and rotation set so
 * it stands where [motion] takes it from where it stands in [document]; its origin as it is. A number that does not
 * change keeps how it is written.
 */
internal fun Session.moving(document: Document, movers: List<Mover>, motion: Transform): Document = movers.fold(document) { was, mover ->
    val at = centred(was, mover)
    val now = placeOf(mover, at)
    when (mover) {
        // Back from the view's coordinates through the frame [now] was found in: the part the view was opened on, moved,
        // moves the view's frame only where no frame holds it (Support Wabeco, 2026-11-25: taken through its own new
        // place, each step moved it again by all it had moved, and turned it, until its place broke down).
        is Mover.Part -> Joining.placing(at, mapOf(mover.part to (partsSeenFrom(at) after motion after now)))
        // A face carried whole: its location; a turn of it is its rotation, set by the ring that turns it.
        is Mover.Face -> faceMoved(at, mover, motion.point(now.point(originOf(mover))) - now.point(originOf(mover)))
        is Mover.Element, is Mover.Volume -> standing(at, mover, motion after now)
    }
}

/**
 * [document] with [mover] standing at [place], in the view's coordinates: its location and rotation set from where
 * what holds it stands, its origin as it is.
 */
private fun Session.standing(document: Document, mover: Mover, place: Transform): Document {
    val part = document.partsById[active] ?: return document
    val thing = locatedOf(document, mover) ?: return document
    val values = evaluation.parameters.inScope
    val own = Locating.frameOf(part, holderOf(document, mover), values).inverse() after place
    val origin = Locating.vectorOf(thing.origin, Dimension.LENGTH, values)
    val location = written(thing.location, own.point(origin), Dimension.LENGTH, values, Locating::lengthsWritten)
    val was = Locating.turnOf(Locating.vectorOf(thing.rotation, Dimension.ANGLE, values))
    val rotation = if (sameTurn(was, own)) thing.rotation else Locating.anglesWritten(Locating.rotationOf(own))
    val moved = thing.located(location = location, rotation = rotation)
    return document.updatingPart(active) { held ->
        when (moved) {
            is dittocad.model.document.Element -> held.copy(elements = held.elements.map { if (it.id == moved.id) moved else it })
            is dittocad.model.document.Feature -> held.updating(moved.id) { moved }
            else -> held
        }
    }
}

/** [now], three numbers, written as [was] where each is the same, else as [write] writes them. */
private fun written(
    was: List<String>,
    now: Vec3,
    dimension: Dimension,
    values: Map<String, Quantity>,
    write: (Vec3) -> List<String>,
): List<String> {
    val before = Locating.vectorOf(was, dimension, values)
    val fresh = write(now)
    return listOf(before.x to now.x, before.y to now.y, before.z to now.z).mapIndexed { axis, (old, new) ->
        if (abs(old - new) <= SAME) was[axis] else fresh[axis]
    }
}

/** Whether [one] and [other] turn the same way, whatever they carry. */
private fun sameTurn(one: Transform, other: Transform): Boolean = listOf(Vec3.X, Vec3.Y, Vec3.Z).all { axis ->
    (one.direction(axis) - other.direction(axis)).length <= SAME
}

/** [document] with [mover]'s own origin set to [point], in the view's coordinates, its location following, nothing moved. */
internal fun Session.originSet(document: Document, mover: Mover, point: Vec3): Document {
    val thing = locatedOf(document, mover) ?: return document
    val place = placeOf(mover, document)
    val origin = Locating.lengthsWritten(place.inverse().point(point))
    val holder = document.partsById[active]?.let { Locating.frameOf(it, holderOf(document, mover), evaluation.parameters.inScope) }
        ?: return document
    val moved = thing.located(location = Locating.lengthsWritten(holder.inverse().point(point)), origin = origin)
    return document.updatingPart(active) { held ->
        when (moved) {
            is dittocad.model.document.Element -> held.copy(elements = held.elements.map { if (it.id == moved.id) moved else it })
            is dittocad.model.document.Feature -> held.updating(moved.id) { moved }
            else -> held
        }
    }
}

/** Where [mover] stands, as written: its location and its rotation; a part's in numbers, as its place is kept. */
internal fun Session.standingOf(mover: Mover): Pair<List<String>, List<String>>? = when (mover) {
    is Mover.Part -> document.partsById[mover.part]?.let {
        val place = Joining.placementOf(document, mover.part)
        Locating.lengthsWritten(place.translation) to Locating.anglesWritten(Locating.rotationOf(place))
    }
    else -> locatedOf(centred(document, mover), mover)?.let { it.location to it.rotation }
}

/**
 * The middle of what [mover], a volume or an element, holds, as drawn, to the micrometre; null where it holds nothing
 * drawn. The run finds it so too ([middleMadeBy], [middleMadeWithin]), so the two give it the same origin.
 */
private fun Session.middleOf(mover: Mover): Vec3? = when (mover) {
    is Mover.Volume -> middleMadeBy(mover.feature, evaluation.bodies.laidOutView())
    is Mover.Element -> middleMadeWithin(part, mover.element, evaluation.bodies.laidOutView())
    is Mover.Part, is Mover.Face -> null
}

/**
 * [document] with [mover], where it stands as it was made, given its middle for its origin, its location following,
 * nothing moved: its handle stood there already, so what moves it moves it from there, and its origin is then its own.
 * Construction has the point it is drawn at for its origin, so its location is where it really stands.
 */
internal fun Session.centred(document: Document, mover: Mover): Document {
    val thing = locatedOf(document, mover) ?: return document
    constructionPointOf(thing)?.let { point ->
        val origin = Locating.vectorOf(thing.origin, Dimension.LENGTH, evaluation.parameters.inScope)
        return if ((origin - point).length <= SAME) document else originSet(document, mover, placeOf(mover, document).point(point))
    }
    if (!thing.standsAsMade) return document
    return middleOf(mover)?.let { originSet(document, mover, it) } ?: document
}

/** Where scope [element] stands from the part's zero: the point its own zero is carried to. */
internal fun Evaluation.offsetOf(element: ElementId?): Vec3 = frameOf(element).point(Vec3.ZERO)

// Two numbers this near, in millimetres or radians, are one: a number not moved keeps how it is written.
private const val SAME = 1e-9
