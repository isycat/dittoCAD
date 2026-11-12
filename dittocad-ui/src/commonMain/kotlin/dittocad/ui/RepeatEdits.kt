package dittocad.ui

import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import kotlin.math.ceil

/** What feature [id] made or acted with: the volume a pattern or a mirror of it repeats; empty for one that made none. */
fun Session.volumesOf(id: FeatureId): List<Body> =
    evaluation.tools[id]?.let(::listOf) ?: evaluation.featureBodies[id]?.values?.toList().orEmpty()

/** What a pattern or a mirror repeats: what [feature] made or acted with, or [body], which it made, whole where one is picked. */
data class Repeated(val feature: FeatureId, val body: BodyId? = null)

/** The volume [repeated] names as it stands now: the body whole, or the feature's volume; empty where there is none. */
fun Session.volumesOf(repeated: Repeated): List<Body> =
    repeated.body?.let { body -> listOfNotNull(evaluation.bodies[body]) } ?: volumesOf(repeated.feature)

/**
 * Repeats [repeated], acting as its feature does, or as new bodies for a whole body: [PATTERN_COUNT] in all along X, each
 * a whole number of millimetres on from the last, half as far again as the volume is wide, so the copies stand apart.
 */
fun Session.pattern(repeated: Repeated) {
    val bounds = volumesOf(repeated).map { it.bounds }.reduceOrNull(Aabb::union) ?: return
    val spacing = ceil((bounds.max.x - bounds.min.x) * PATTERN_SPREAD).toLong().coerceAtLeast(1)
    val placement = Placement.Along(Axis.X, "$spacing mm")
    add("pattern", PatternFeature(repeated.feature, placement, PATTERN_COUNT, operationOf(repeated), repeated.body))
}

/** Reflects [repeated] in the YZ plane, acting as its feature does, or as a new body for a whole body: the plane is set in the inspector. */
fun Session.mirror(repeated: Repeated) {
    if (volumesOf(repeated).isEmpty()) return
    add("mirror", MirrorFeature(repeated.feature, PlaneReference.Principal(), operationOf(repeated), repeated.body))
}

/** What a repeat does with its volume: a whole body's copies are bodies of their own; a feature's do what it does. */
private fun Session.operationOf(repeated: Repeated): Operation =
    repeated.body?.let { Operation.NewBody } ?: part.feature(repeated.feature).definition.operation ?: Operation.NewBody

/** How many a new pattern holds with its source. */
private const val PATTERN_COUNT = "3"

/** How far apart a new pattern's copies stand, for the width of what they repeat. */
private const val PATTERN_SPREAD = 1.5
