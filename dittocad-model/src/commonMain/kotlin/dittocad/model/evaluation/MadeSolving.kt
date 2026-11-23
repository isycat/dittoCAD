package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.Anchor
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceRotation
import dittocad.model.document.Feature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.RotationAxis
import dittocad.model.document.SnapLink
import dittocad.model.document.locatedAt
import dittocad.model.document.locationsHeld
import dittocad.model.document.rotatedTo
import dittocad.model.document.rotationsHeld
import dittocad.numbers.Notation
import kotlin.math.abs
import kotlin.math.atan2

/*
 * Links holding a face only the feature holding its place makes (Model: links): its location where what made it holds
 * it, and the way it faces where it is linked parallel to another face. The face is not there before the feature applies,
 * so each is solved once it has: where the link would put it otherwise, the feature is made anew as the link puts it.
 */

/**
 * This feature with [links] solved as what it made, now among what the run has [reached], puts them, with the links it
 * met: a face's location where what made the face holds it, and the way a face it holds faces.
 */
internal fun Feature.made(links: List<SnapLink>, reached: RunSoFar, writes: Notation): Met =
    links.fold(Met(this, emptyList())) { met, link ->
        (met.feature.makerFaceLocationSolved(link, reached, writes) ?: met.feature.facingSolved(link, reached, writes))
            ?.let { Met(it, met.links + link) } ?: met
    }

/**
 * This feature, which made the face [link] holds the place of and holds its location, with that location set so the
 * face's middle, or the point [SnapLink.handle]'s `from` names from it, stands along each of the model's axes the link
 * names at the link's place, its offset beyond it, as the window's drag of the face's move handle sets it; null where it
 * is not one the model solves. Solved once it has applied, for a flat face, its location read back through where its
 * scope stands and its own reflection, growth, location and rotation ([carry]). One it also turns, about
 * lines that stay where they are, is carried along the way it faced before its turns ([TurnedSlide]).
 */
internal fun Feature.makerFaceLocationSolved(link: SnapLink, reached: RunSoFar, writes: Notation): Feature? {
    val owner = link.handle.of as? HandleOwner.Face ?: return null
    if (!reached.applied || !holdsOnceApplied(owner)) return null
    val carry = carry(reached) ?: return null
    val face = flatFaceOf(owner.face, owner.body, reached) ?: return null
    val (directions, target) = link.faceTarget(reached) ?: return null
    val was = locationsHeld.lastOrNull { it.face == owner.face && it.body == owner.body }?.location ?: AT_ORIGIN
    val values = lengthsOf(was) ?: return null
    val middle = middleOf(face)
    val by = reaching(middle, directions, target.first, target.second, writes)
        ?.let { reach -> shiftOf(owner, face, (reach - middle) to directions, carry to reached) } ?: return null
    val now = keptWritten(was, values, values + by)
    return if (now == was) this else locatedAt(FaceLocation(owner.face, now, owner.body))
}

/**
 * How far this must carry [owner]'s [face], in its own coordinates, for the face's middle to move [by] along its ways,
 * [carried]'s carry taking what this writes to where the face is made: as far, taken back, where this does not turn it;
 * else as far as its turned face slides there ([TurnedSlide]).
 */
private fun Feature.shiftOf(owner: HandleOwner.Face, face: Face, by: Pair<Vec3, List<Vec3>>, carried: Pair<OwnMotion, RunSoFar>): Vec3? {
    val (carry, reached) = carried
    val turns = rotationsHeld.filter { it.face == owner.face }
    if (turns.isEmpty()) return carry.back.direction(by.first)
    val body = reached.bodies.values.firstOrNull { face in it.faces } ?: return null
    return turnedSlideOf(turns, body to face, carry, reached)?.shiftFor(by.first, by.second)
}

/**
 * Whether the place of [owner]'s face this holds is solved once it has applied: what made the face, or an extension or
 * cut of the face alone that turns it, which turns it where its location leaves it.
 */
private fun Feature.holdsOnceApplied(owner: HandleOwner.Face): Boolean = when (val move = definition) {
    is FaceMoveFeature -> move.face == owner.face && move.body == owner.body && move.others.isEmpty() && move.rotations.isNotEmpty()
    else -> true
}

/**
 * This feature, which holds the rotations of the face [link] holds parallel to another flat face, with the face turned
 * to be parallel to it the way it nearly faces, as the window's follow of the link turns it: about an edge of its own
 * along the turn, else the line it was last turned about where that still turns it so, else a line through its middle;
 * the last turn about that line set to the whole. Null where it is not one the model solves; this very feature where
 * the face is parallel already. Solved once it has applied, the face as it made or moved it.
 */
internal fun Feature.facingSolved(link: SnapLink, reached: RunSoFar, writes: Notation): Feature? {
    val owner = link.handle.of as? HandleOwner.Face ?: return null
    if (!reached.applied || link.handle.names != listOf(HandleNames.FACING)) return null
    val carry = carry(reached) ?: return null
    val own = flatFaceOf(owner.face, owner.body, reached) ?: return null
    val other = (link.to as? Anchor.OnFace)?.takeIf { it.part == link.handle.part }?.face?.faces(reached.bodies)?.firstOrNull()
        ?.takeIf { it.surface is Plane } ?: return null
    val middle = middleOf(own)
    val normal = own.normalAt(middle).normalized()
    val facing = other.normalAt(middleOf(other)).normalized().let { if (it dot normal < 0.0) -it else it }
    val across = normal cross facing
    if (across.length <= PARALLEL) return this
    val axis = across.normalized()
    val angle = atan2(across.length, normal dot facing)
    val line = edgeAlong(own, axis) ?: lastLine(owner, axis, carry.carry) ?: Line(middle, axis)
    return turnedAbout(owner, line, if (line.direction dot axis < 0.0) -angle else angle, carry to reached, writes)
}

/**
 * This with [owner]'s face turned about [line], in the model's coordinates, by [angle] radians more than it is, the line
 * written where [carried]'s carry takes what this holds from.
 */
private fun Feature.turnedAbout(
    owner: HandleOwner.Face,
    line: Line,
    angle: Double,
    carried: Pair<OwnMotion, RunSoFar>,
    writes: Notation,
): Feature? {
    val (carry, reached) = carried
    val own = carry.back
    val origin = own.point(line.origin)
    val direction = own.direction(line.direction).normalized()
    val about = RotationAxis.Fixed(listOf(origin.x, origin.y, origin.z), listOf(direction.x, direction.y, direction.z))
    val last = rotationsHeld.lastOrNull { it.face == owner.face }?.takeIf { it.about == about && it.body == owner.body }
    val from = last?.let { evaluateExpression(it.angle, reached.parameters).valueOrNull() }
        ?.let { if (it.dimension == Dimension.ANGLE) it.value else return null } ?: 0.0
    return rotatedTo(FaceRotation(owner.face, about, writes.angle(from + angle), owner.body))
}

/** A line along a straight edge of [face] that runs along [axis], which stays where it is as the face turns about it. */
private fun edgeAlong(face: Face, axis: Vec3): Line? = face.edges.firstOrNull { edge ->
    val along = edge.endVertex.position - edge.startVertex.position
    edge.curve is Line && along.length > 0.0 && abs(abs(along.normalized() dot axis) - 1.0) <= PARALLEL
}?.let { Line(it.startVertex.position, axis) }

/** The line [owner]'s face was last turned about, carried by [place] from where it is written, where it runs along [axis]. */
private fun Feature.lastLine(owner: HandleOwner.Face, axis: Vec3, place: Transform): Line? {
    val last = rotationsHeld.lastOrNull { it.face == owner.face }?.about as? RotationAxis.Fixed ?: return null
    val (x, y, z) = last.origin
    val (a, b, c) = last.direction
    val direction = place.direction(Vec3(a, b, c)).normalized()
    return Line(place.point(Vec3(x, y, z)), direction).takeIf { abs(abs(direction dot axis) - 1.0) <= PARALLEL }
}

/**
 * What carries a place this feature writes of a face it holds, a location or a line it turns about, to where the run has
 * [reached] the face: where its scope stands, then its own reflection, growth, location and rotation, as the window
 * carries them ([motionIn]): a face moved a millimetre as it is made moves as many times that as it is grown.
 */
private fun Feature.carry(reached: RunSoFar): OwnMotion? =
    motionIn(reached.place, reached.parameters, reached.bodies, reached.datums)?.from(reached.place)

// How far apart, as the sine of the angle between them, two faces may lean and still be parallel: the window's measure.
private const val PARALLEL = 1e-9
