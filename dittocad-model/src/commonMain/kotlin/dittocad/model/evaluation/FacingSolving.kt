package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Feature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.SnapLink
import dittocad.numbers.Notation
import kotlin.math.abs
import kotlin.math.atan2

/*
 * A thing's rotation held by a link (Model: links), as the window's turn of it sets it: facing, its own Z turned the
 * least way to run along the direction of the place it is held to; aiming, turned about its own Z so its own X points at
 * the place. Its rotation is written as numbers, each axis it leaves as it was kept as written.
 */

/** This feature with its rotation as [link] holds it, where it holds it facing or aiming; null where it is not one the model solves. */
internal fun Feature.rotationSolved(link: SnapLink, reached: RunSoFar, writes: Notation): Feature? {
    if (link.handle.of != HandleOwner.Feature(id) || (link.offset.isNotBlank() && link.to !is Anchor.Turned)) return null
    val turned = when (link.handle.names) {
        listOf(HandleNames.FACING) -> link.facingWay(reached)?.let { facing(it, reached) }
        listOf(HandleNames.AIMING) -> link.to.point(reached.bodies, reached.datums, reached.sketched)?.let { aiming(it, reached) }
        else -> null
    } ?: return null
    return rotatedBy(turned, reached, writes)
}

/**
 * When this link is solved among a thing's: one holding it facing first, as its location runs along the axes that turns;
 * its location next; one aiming it last, which turns it about its own Z where it then stands.
 */
internal val SnapLink.solvingRank: Int get() = when (handle.names) {
    listOf(HandleNames.FACING) -> 0
    listOf(HandleNames.AIMING) -> 2
    else -> 1
}

/** Whether this link holds anything of a thing but its rotation: its location, or a size. */
internal val SnapLink.holdsBeyondRotation: Boolean
    get() = handle.names != listOf(HandleNames.FACING) && handle.names != listOf(HandleNames.AIMING)

/**
 * The way [this] link holds a thing facing: its place's way, turned about the line of an [Anchor.Turned] by the angle its
 * offset gives, none given turning it none; null where the place is not there or the offset is not an angle.
 */
private fun SnapLink.facingWay(reached: RunSoFar): Vec3? {
    val way = to.direction(reached) ?: return null
    val turned = to as? Anchor.Turned ?: return way
    val angle = if (offset.isBlank()) 0.0 else angleOf(offset, reached.parameters) ?: return null
    val axis = turned.about.direction(reached) ?: return null
    return Transform.rotation(axis.normalized(), angle).direction(way)
}

/** The way the place [this] names faces, as the run has [reached] it ([carrier]): a plane's normal, a line's or an axis's way. */
private fun Anchor.direction(reached: RunSoFar): Vec3? = carrier(reached.bodies, reached.datums, reached.sketched)?.way

/** Where this stands, in the model, its scope standing where [reached] places it. */
private fun Feature.whole(reached: RunSoFar): Transform = reached.place after Locating.transformOf(this, reached.parameters)

/** How far, in radians, this may miss what it is turned to and stay: construction is written as finely as a place on the model. */
private val Feature.aimed: Double get() = if (definition is ConstructionFeature) SAME else AIMED

/** The least turn, in the model, that takes this feature's own Z to run along [way], either way along it. */
private fun Feature.facing(way: Vec3, reached: RunSoFar): Transform {
    val own = whole(reached).direction(Vec3.Z).normalized()
    val wanted = if ((own dot way) < 0.0) -way else way
    val across = own cross wanted
    // Facing already, as near as its angles written allow, it stays, as an aim does: turned again it would chase their
    // rounding, and never settle where its angles are near a quarter turn about Y, A and C there one turn.
    return if (across.length <= aimed) Transform.IDENTITY else Transform.rotation(across, atan2(across.length, own dot wanted))
}

/** The turn about this feature's own Z, in the model, that points its own X at [place], seen along its Z. */
private fun Feature.aiming(place: Vec3, reached: RunSoFar): Transform? {
    val whole = whole(reached)
    val z = whole.direction(Vec3.Z).normalized()
    val x = whole.direction(Vec3.X).normalized()
    val origin = whole.point(Locating.vectorOf(origin, Dimension.LENGTH, reached.parameters))
    val towards = (place - origin).let { it - z * (it dot z) }
    if (towards.length <= PARALLEL) return null
    val angle = atan2((x cross towards) dot z, x dot towards)
    // Aimed already, as near as its written origin and angles allow, it stays: turned again it would chase their rounding.
    return if (abs(angle) <= aimed) Transform.IDENTITY else Transform.rotation(z, angle)
}

/**
 * This feature turned by [turn], in the model, about its own origin: its rotation, written in its scope's axes, made the
 * one that turns as its own turn does after [turn]; null where its rotation is not written as numbers. Its origin stays
 * where it is written, so its location is solved after.
 */
private fun Feature.rotatedBy(turn: Transform, reached: RunSoFar, writes: Notation): Feature? {
    if (turn == Transform.IDENTITY) return this
    val written = rotation.map { angleOf(it) ?: return null }
    val own = Locating.turnOf(Vec3(written[0], written[1], written[2]))
    val scope = reached.place.let { Transform(it.row0, it.row1, it.row2, Vec3.ZERO) }
    val angles = Locating.rotationNear(scope.inverse() after turn after scope after own, Vec3(written[0], written[1], written[2]))
    val fine = Locating.anglesWritten(angles).takeIf { definition is ConstructionFeature }
    val turned = listOf(angles.x, angles.y, angles.z).mapIndexed { axis, angle ->
        if (abs(angle - written[axis]) <= SAME) rotation[axis] else fine?.get(axis) ?: writes.angle(angle)
    }
    return if (turned == rotation) this else copy(rotation = turned)
}

/** What [written] comes to as an angle, in radians, with [parameters] read; a number alone without them. */
private fun angleOf(written: String, parameters: Map<String, Quantity> = emptyMap()): Double? =
    evaluateExpression(written.trim(), parameters).valueOrNull()?.takeIf { it.dimension == Dimension.ANGLE }?.value

// How far apart, as the sine of the angle between them, two ways may lean and still be one: the window's measure; and two angles, in radians, that are one.
private const val PARALLEL = 1e-9
private const val SAME = 1e-9

// How far, in radians, its own X may miss the place it is aimed at and be aimed: a micrometre's miss a hundred
// millimetres off, above what its angles written to a ten-thousandth of a degree and its origin to the micrometre leave.
private const val AIMED = 1e-5
