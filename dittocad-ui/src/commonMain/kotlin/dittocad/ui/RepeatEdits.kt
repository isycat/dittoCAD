package dittocad.ui

import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.model.document.Axis
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorPlane
import dittocad.model.document.Operation
import dittocad.model.document.Placement
import kotlin.math.ceil

/** What feature [id] made or acted with: the volume a pattern or a mirror of it repeats; empty for one that made none. */
fun Session.volumesOf(id: FeatureId): List<Body> =
    evaluation.tools[id]?.let(::listOf) ?: evaluation.featureBodies[id]?.values?.toList().orEmpty()

/**
 * Repeats what feature [source] made or acted with, acting as it does: [PATTERN_COUNT] in all along X, each a whole
 * number of millimetres on from the last, half as far again as the volume is wide, so the copies stand apart.
 */
fun Session.pattern(source: FeatureId) {
    val bounds = volumesOf(source).map { it.bounds }.reduceOrNull(Aabb::union) ?: return
    val spacing = ceil((bounds.max.x - bounds.min.x) * PATTERN_SPREAD).toLong().coerceAtLeast(1)
    add("Pattern", FeatureDefinition.Pattern(source, Placement.Along(Axis.X, "$spacing mm"), PATTERN_COUNT, operationOf(source)))
}

/** Reflects what feature [source] made or acted with in the YZ plane, acting as it does: the plane is set in the inspector. */
fun Session.mirror(source: FeatureId) {
    if (volumesOf(source).isEmpty()) return
    add("Mirror", FeatureDefinition.Mirror(source, MirrorPlane.Principal(), operationOf(source)))
}

/** What a repeat of [source] does with its volume: what the source does, a new body for one that takes no operation. */
private fun Session.operationOf(source: FeatureId): Operation = part.feature(source).definition.operation ?: Operation.NewBody

/** How many a new pattern holds with its source. */
private const val PATTERN_COUNT = "3"

/** How far apart a new pattern's copies stand, for the width of what they repeat. */
private const val PATTERN_SPREAD = 1.5
