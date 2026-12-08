package dittocad.ui

import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Problem

/**
 * The sketch whose constraints cannot all hold that [problem] comes of: the sketch that failed, or one the feature that
 * failed is made from; null where none of those conflicts.
 */
internal fun Session.conflictedSketchOf(problem: Problem): FeatureId? {
    val feature = part.featureOrNull(problem.feature) ?: return null
    val sketches = if (feature.definition is SketchFeature) listOf(feature.id) else feature.definition.sketchesRead
    return sketches.firstOrNull { evaluation.sketches[it]?.conflicting?.isNotEmpty() == true }
}

/** The constraints of [sketch] that cannot all hold, each numbered and named as the sketch's list names it. */
internal fun Session.conflictingNames(sketch: FeatureId): List<Pair<Int, String>> {
    val drawn = sketchOf(this, sketch) ?: return emptyList()
    val solved = evaluation.sketches[sketch] ?: return emptyList()
    val names = SketchNames(drawn, solved)
    return solved.conflicting.sorted().mapNotNull { index ->
        drawn.constraints.getOrNull(index)?.let { index to "${index + 1}. ${names.constraint(it)}" }
    }
}

/**
 * Why [sketch]'s constraints fail, each named: "Its constraints cannot all hold: 3. Horizontal Line 20 mm; 5. ...", or
 * where solving them did not settle, that they do not settle from where it is drawn.
 */
internal fun Session.conflictWhy(sketch: FeatureId): String {
    val failing = if (evaluation.sketches[sketch]?.unsettled ==
        true
    ) {
        Language.spoken.doNotSettleFromWhereIt()
    } else {
        Language.spoken.cannotAllHold()
    }
    return "${part.featureOrNull(sketch)?.name ?: "The sketch"}'s constraints $failing: " +
        conflictingNames(sketch).joinToString("; ") { it.second }
}

/** The ways out of [sketch]'s conflict, each one click: open the sketch, or delete one of the constraints in it. */
internal fun Session.conflictFixes(sketch: FeatureId): List<Fix> {
    val name = part.featureOrNull(sketch)?.name ?: return emptyList()
    val open = Fix("Open $name") { openSketch(sketch) }
    // From the sketch as it is defined, not as the conflict left it solved: a shape no constraints agree on is no start.
    val deletes = conflictingNames(sketch).map { (index, named) ->
        Fix("Delete $named") {
            update(sketch) { current ->
                val drawn = (current.definition as SketchFeature).sketch
                current.copy(definition = SketchFeature(drawn.copy(constraints = drawn.constraints.filterIndexed { at, _ -> at != index })))
            }
        }
    }
    return listOf(open) + deletes
}
