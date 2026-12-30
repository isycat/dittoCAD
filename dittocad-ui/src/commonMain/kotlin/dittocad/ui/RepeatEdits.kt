package dittocad.ui

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.RotationAxis
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.stepDirection
import kotlin.math.abs
import kotlin.math.ceil

/**
 * What feature [id] made or acted with: the volume a pattern or a mirror of it repeats, each placed one its solid where
 * it stands and its motion, nothing laid out; empty for one that made none.
 */
fun Session.volumesOf(id: FeatureId): List<Volume> =
    evaluation.tools[id]?.let { listOf(Volume.of(it)) } ?: evaluation.featureBodies[id]?.values?.toList().orEmpty()

/** What a pattern or a mirror repeats: what [feature] made or acted with, or [body], which it made, whole where one is picked. */
data class Repeated(val feature: FeatureId, val body: BodyId? = null)

/** The volume [repeated] names as it stands now: the body whole, or the feature's volume; empty where there is none. */
fun Session.volumesOf(repeated: Repeated): List<Volume> =
    repeated.body?.let { body -> listOfNotNull(evaluation.bodies[body]) } ?: volumesOf(repeated.feature)

/**
 * Repeats [repeated], acting as its feature does, or as new bodies for a whole body: [PATTERN_COUNT] in all along X,
 * each a whole number of millimetres on from the last, half as far again as the volume is wide, so the copies stand
 * apart. Its count is open to type, and the next click on the model sets which way it goes: a round face to repeat
 * round, a straight edge, a construction line or a flat face square to an axis to repeat along. One of those [given],
 * picked with the volume, sets it at once, with nothing left to click.
 */
fun Session.pattern(repeated: Repeated, given: Pick? = null) {
    val bounds = volumesOf(repeated).map { it.bounds }.reduceOrNull(Aabb::union) ?: return
    val pattern = PatternFeature(
        repeated.feature,
        Placement.Along(Axis.X, "${spacingOf(bounds, Axis.X)} mm"),
        PATTERN_COUNT,
        operationOf(repeated),
        repeated.body,
    )
    madeWith(pattern, given, "pattern")
}

// Adds [definition] as [base], placed by what was picked with its volume, [given], where that places it, and nothing
// left to click; else it waits for the click that places it.
private fun Session.madeWith(definition: FeatureDefinition, given: Pick?, base: String) {
    val placed = given?.let { placedBy(definition, it) }
    val id = add(base, placed ?: definition)
    if (placed == null) waitForPick(id)
}

/**
 * Along the line [along] names, as it lies now, the copies of [repeated] half as far again apart as it is wide that
 * way; null where the line is not there.
 */
internal fun Session.alongLine(repeated: Repeated, along: RotationAxis): Placement.Along? {
    val bounds = volumesOf(repeated).map { it.bounds }.reduceOrNull(Aabb::union) ?: return null
    val direction = stepDirection(along, evaluation.bodies.laidOutView(), evaluation.datums) ?: return null
    return Placement.Along(spacing = "${spacingAlong(bounds, direction)} mm", along = along)
}

/**
 * How far apart copies of what lies in [bounds] stand along [direction], a pattern of a part's volumes or of parts:
 * half as far again as it is wide that way, in whole millimetres.
 */
internal fun spacingAlong(bounds: Aabb, direction: Vec3): Long {
    val wide = abs(direction.x) * (bounds.maxX - bounds.minX) + abs(direction.y) * (bounds.maxY - bounds.minY) +
        abs(direction.z) * (bounds.maxZ - bounds.minZ)
    return ceil(wide * PATTERN_SPREAD).toLong().coerceAtLeast(1)
}

/**
 * Reflects [repeated] in the YZ plane, acting as its feature does, or as a new body for a whole body; the next click on
 * a flat face or a construction plane reflects it in that instead. One of those [given],
 * picked with the volume, reflects it in that at once, with nothing left to click.
 */
fun Session.mirror(repeated: Repeated, given: Pick? = null) {
    if (volumesOf(repeated).isEmpty()) return
    madeWith(MirrorFeature(repeated.feature, PlaneReference.Principal(), operationOf(repeated), repeated.body), given, "mirror")
}

// [id], just made, waits for the click that places it, where its making was kept.
private fun Session.waitForPick(id: FeatureId) {
    if (part.featureOrNull(id) != null) view.pickingFace = id
}

/** How far apart copies of what lies in [bounds] stand along [axis]: half as far again as it is wide, in whole millimetres. */
internal fun spacingOf(bounds: Aabb, axis: Axis): Long {
    val (low, high) = when (axis) {
        Axis.X -> bounds.minX to bounds.maxX
        Axis.Y -> bounds.minY to bounds.maxY
        Axis.Z -> bounds.minZ to bounds.maxZ
    }
    return ceil((high - low) * PATTERN_SPREAD).toLong().coerceAtLeast(1)
}

/** What a repeat does with its volume: a whole body's copies are bodies of their own; a feature's do what it does. */
private fun Session.operationOf(repeated: Repeated): Operation =
    repeated.body?.let { Operation.NewBody } ?: part.feature(repeated.feature).definition.operation ?: Operation.NewBody

/** How many a new pattern holds with its source. */
internal const val PATTERN_COUNT = "3"

/** How far apart a new pattern's copies stand, for the width of what they repeat. */
private const val PATTERN_SPREAD = 1.5
