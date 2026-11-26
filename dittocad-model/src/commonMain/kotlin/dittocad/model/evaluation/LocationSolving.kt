package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Element
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Located
import dittocad.model.document.SnapLink
import dittocad.model.document.standsAsMade
import dittocad.numbers.Notation
import kotlin.math.abs

/**
 * This feature with its location as [link] holds it ([locationMeeting]), written in its scope's own coordinates, as
 * where its scope stands carries it; null where it is not one the model solves. One grown or reflected is solved too:
 * its growth and reflection come before its location carries it, so its location handle stands, and moves, as any
 * feature's does.
 */
internal fun Feature.locationSolved(link: SnapLink, reached: RunSoFar, writes: Notation): Feature? {
    if (link.handle.of != HandleOwner.Feature(id)) return null
    return locationMeeting(link, reached, reached.place, writes)?.let { if (it == location) this else copy(location = it) }
}

/**
 * Element [element] with its location as [links] hold it, among what the run has [reached] when it is to be included,
 * its location written where the scope holding it stands ([RunSoFar.place]), with the links it met: the element as it
 * is where none of them is one the model solves.
 */
internal fun placeMeeting(element: Element, links: List<SnapLink>, reached: RunSoFar, writes: Notation): Pair<Element, List<SnapLink>> =
    links.fold(element to emptyList()) { (now, met), link ->
        val location = now.takeIf { link.handle.of == HandleOwner.Element(it.id) }
            ?.locationMeeting(link, reached, reached.place, writes)
        if (location == null) now to met else now.copy(location = location) to met + link
    }

/**
 * The location that brings the point [link] holds, this thing's origin or a point [SnapLink.handle]'s `from` names in its
 * own turned axes, along each of its own axes the link names to the link's place, its offset beyond it, as the run has
 * [reached] it, this standing in [holder]; null where it is not one the model solves. The same move the window's drag of
 * its move handle makes: its rotation and its origin stay as they are, only its location changes, each coordinate that
 * does not keeping how it is written. Solved only where it has been given a place of its own (one standing as it was
 * made has its handle at its middle, which only the window measures), its location written as numbers, as a drag
 * writes it.
 */
private fun Located.locationMeeting(link: SnapLink, reached: RunSoFar, holder: Transform, writes: Notation): List<String>? {
    val axes = axesHeldBy(link) ?: return null
    val written = location.map(reached::heldValue).takeIf { null !in it }?.filterNotNull() ?: return null
    val (place, off) = link.reached(reached.bodies, reached.parameters, reached.datums, reached.sketched) ?: return null
    val values = reached.parameters
    val whole = holder after Locating.transformOf(this, values)
    val from = link.handle.from
    val held = if (from.isEmpty()) place else place - whole.direction(Vec3(from[0], from[1], from[2]))
    val at = whole.point(Locating.vectorOf(origin, Dimension.LENGTH, values))
    val directions = axes.map { whole.direction(UNIT[it]).normalized() }
    val moved = holder.inverse().point(reaching(at, directions, held, off, writes, holder) ?: return null)
    val fresh = Locating.lengthsWritten(moved)
    return listOf(moved.x, moved.y, moved.z).mapIndexed { axis, value ->
        if (abs(value - written[axis]) <= SAME) location[axis] else fresh[axis]
    }
}

/** The axes of its own, by number, along which [link] holds this; null where it is not one the model solves. */
private fun Located.axesHeldBy(link: SnapLink): List<Int>? {
    val axes = link.handle.names.map(HandleNames.LOCATION::indexOf)
    val from = link.handle.from
    val named = axes.isNotEmpty() && -1 !in axes
    return axes.takeIf { named && (from.isEmpty() || from.size == AXES) && !handleAtMiddle }
}

/** Whether its handle stands at the middle of what it makes, which only the window measures: construction makes none, so its stands at its origin. */
private val Located.handleAtMiddle: Boolean get() = standsAsMade && (this as? Feature)?.definition !is ConstructionFeature

/**
 * The point at [at] carried along each of [directions] in turn, as the window's drag of that arrow carries it, until it
 * stands [off] beyond [held] along it. Along one of the axes of [writtenIn], where its numbers are written, the number it
 * comes to there is written as a drag writes a length; along any other way it reaches the place itself: rounded along a
 * turned axis, it would stand off the place by up to half the last digit along each of its axes, which no number
 * written shows, and what is solved from where it stands (an aim, a turn) would chase that each time it is solved.
 */
internal fun reaching(
    at: Vec3,
    directions: List<Vec3>,
    held: Vec3,
    off: Double,
    writes: Notation,
    writtenIn: Transform = Transform.IDENTITY,
): Vec3? = directions.fold(at as Vec3?) { point, direction ->
    if (point == null) return@fold null
    val exact = point + direction * ((held dot direction) + off - (point dot direction))
    val axis = UNIT.indices.firstOrNull { abs(abs(writtenIn.direction(UNIT[it]).normalized() dot direction) - 1.0) < GIMBAL }
        ?: return@fold exact
    val own = writtenIn.inverse().point(exact)
    val coordinates = doubleArrayOf(own.x, own.y, own.z)
    coordinates[axis] = numberOf(writes.length(coordinates[axis])) ?: return@fold null
    writtenIn.point(Vec3(coordinates[0], coordinates[1], coordinates[2]))
}

/**
 * This extension or cut with the location it holds of its own face as [link] holds that face's place: the face's middle,
 * or the point [SnapLink.handle]'s `from` names from it, carried along each of the model's axes the link names to the
 * link's place, its offset beyond it, as the window's drag of the face's move handle carries it; null where it is not
 * one the model solves. Only a move of one flat face alone, not rotated, by a distance written as a number, is solved so:
 * before it applies, the face's middle is then carried by its distance along its normal and by its location, written in
 * its scope's own coordinates. Where what it makes leaves the face otherwise, the end of the run finds the link apart and
 * leaves it to the window.
 */
internal fun Feature.faceLocationSolved(link: SnapLink, reached: RunSoFar, writes: Notation): Feature? {
    val owner = link.handle.of as? HandleOwner.Face ?: return null
    val move = (definition as? FaceMoveFeature)?.takeIf { it.movesAlone(owner) } ?: return null
    val (directions, target) = link.faceTarget(reached) ?: return null
    return move.locatedTo(owner, directions, target, reached, writes)?.let { copy(definition = it) }
}

/**
 * The model's axes this link, holding a face's place, names, and where along them it puts the face's middle: its place
 * less the point its handle's `from` names from the middle, with its offset beyond; null where it names none or its place
 * is not among what the run has [reached].
 */
internal fun SnapLink.faceTarget(reached: RunSoFar): Pair<List<Vec3>, Pair<Vec3, Double>>? {
    val axes = handle.names.map(HandleNames.LOCATION::indexOf).takeIf { it.isNotEmpty() && -1 !in it } ?: return null
    val (place, off) = reached(reached.bodies, reached.parameters, reached.datums, reached.sketched) ?: return null
    val from = handle.from.takeIf { it.size == AXES }?.let { (x, y, z) -> Vec3(x, y, z) } ?: Vec3.ZERO
    return axes.map { UNIT[it] } to (place - from to off)
}

/**
 * This move with the location of [owner]'s face set so its middle stands along each of [directions] [target]'s point
 * along it, its offset beyond; this very move where it stands so already, null where its numbers are not numbers.
 */
private fun FaceMoveFeature.locatedTo(
    owner: HandleOwner.Face,
    directions: List<Vec3>,
    target: Pair<Vec3, Double>,
    reached: RunSoFar,
    writes: Notation,
): FaceMoveFeature? {
    val location = lengthsOf(locationOf(owner)) ?: return null
    val middle = middleReached(this, location, reached) ?: return null
    val reach = reaching(middle, directions, target.first, target.second, writes) ?: return null
    val was = locationOf(owner)
    val now = keptWritten(was, location, location + reached.place.inverse().direction(reach - middle))
    val kept = locations.filterNot { it.face == owner.face && it.body == owner.body }
    return if (now == was) this else copy(locations = kept + FaceLocation(owner.face, now, owner.body))
}

/** The location this holds of [owner]'s face, as written; nothing where it holds none. */
private fun FaceMoveFeature.locationOf(owner: HandleOwner.Face): List<String> =
    locations.lastOrNull { it.face == owner.face && it.body == owner.body }?.location ?: AT_ORIGIN

/** Three lengths [written] as numbers; null where one is not a number. */
internal fun lengthsOf(written: List<String>): Vec3? =
    written.mapNotNull(::numberOf).takeIf { it.size == written.size }?.let { (x, y, z) -> Vec3(x, y, z) }

/** [moved] written as a location is, each coordinate as near [values] as nothing keeping how [was] writes it. */
internal fun keptWritten(was: List<String>, values: Vec3, moved: Vec3): List<String> {
    val fresh = Locating.lengthsWritten(moved)
    val before = listOf(values.x, values.y, values.z)
    return listOf(moved.x, moved.y, moved.z).mapIndexed { axis, value -> if (abs(value - before[axis]) <= SAME) was[axis] else fresh[axis] }
}

/** Whether this moves [owner]'s face alone, unturned. */
private fun FaceMoveFeature.movesAlone(owner: HandleOwner.Face): Boolean =
    face == owner.face && body == owner.body && others.isEmpty() && rotations.isEmpty()

/**
 * The middle of [move]'s face where the move leaves it, carried by [location]: before the move applies, where its face
 * stands, carried by its distance along its normal and by its location; once it has, where it is.
 */
private fun middleReached(move: FaceMoveFeature, location: Vec3, reached: RunSoFar): Vec3? {
    val face = flatFaceOf(move, reached) ?: return null
    val middle = middleOf(face)
    if (reached.applied) return middle
    return numberOf(move.distance)?.let { middle + face.normalAt(middle) * it + reached.place.direction(location) }
}

/** [move]'s one face as the run has [reached] it, where it is flat. */
private fun flatFaceOf(move: FaceMoveFeature, reached: RunSoFar): Face? = flatFaceOf(move.face, move.body, reached)

/** The one face [face] names, on [body] where it names one, as the run has [reached] it, where it is flat. */
internal fun flatFaceOf(face: FaceReference, body: BodyId?, reached: RunSoFar): Face? =
    (if (body == null) reached.bodies.values else listOfNotNull(reached.bodies[body]))
        .mapNotNull { it.faceOfName(FaceName(face.value)) }.singleOrNull()?.takeIf { it.surface is Plane }

private const val AXES = 3
private val UNIT = listOf(Vec3.X, Vec3.Y, Vec3.Z)

// Two lengths this near, in millimetres, are one: a coordinate not moved keeps how it is written.
private const val SAME = 1e-9
