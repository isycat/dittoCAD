package dittocad.model.evaluation

import dittocad.model.document.BodyId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/**
 * Why feature [id] of [part], which this order could not place, was not: the way round the loop it is in, each step
 * named, or the step in a loop it waits for.
 */
internal fun ScopeOrder.loopProblem(part: Part, id: FeatureId, alsoNeeds: (Feature) -> List<FeatureId>): Problem {
    val named = { step: OrderStep ->
        when (step) {
            is OrderStep.Apply -> Names.of(part, step.feature)
            is OrderStep.Include -> part.elementsById[step.element]?.name
        }?.let { "\"$it\"" } ?: "another"
    }
    val self = OrderStep.Apply(id)
    val loop = loopOf(self)
    return if (loop != null) {
        // Each step of the way round with what it builds on next, the step itself first and last.
        val links = (listOf(self) + loop).zipWithNext()
        val how = links.map { (reader, read) -> reader to read to howBuilds(part, reader, read, alsoNeeds) }
        val way = how.withIndex().joinToString(", which ") { (at, link) ->
            val (steps, builds) = link
            (builds?.read ?: { "builds on $it" })(if (at == how.lastIndex) "it" else named(steps.second))
        }
        val fixes = how.mapNotNull { (steps, builds) -> builds?.fix?.invoke(named(steps.first), named(steps.second)) }.distinct()
        Problem(
            "depends on itself: it $way",
            id,
            remedy = fixes.takeIf { it.isNotEmpty() }?.joinToString(", or ") ?: "change one of them so it no longer builds on the other",
        )
    } else {
        val waited = waitsFor(self)
        Problem("waits for ${waited?.let(named) ?: "another"}, which depends on itself", id, remedy = "fix that one first")
    }
}

// How [reader] builds on [read] where both are features of the part; null where either is an element taken in whole.
private fun howBuilds(part: Part, reader: OrderStep, read: OrderStep, alsoNeeds: (Feature) -> List<FeatureId>): Builds? {
    val feature = (reader as? OrderStep.Apply)?.feature?.let(part::featureOrNull) ?: return null
    return (read as? OrderStep.Apply)?.let { HowBuilt(part, alsoNeeds).on(feature, it.feature) }
}

/**
 * The volumes an element is set to act on that are [missing] from [part] as it stands: named where the elements that
 * made them are still listed, suppressed or failed; one whose element is gone too has no name left, and is told as what
 * it was to this one.
 */
internal fun notThere(part: Part, missing: List<BodyId>): Problem {
    val one = missing.size == 1
    val named = missing.takeIf { all -> all.all { part.featureOrNull(it.creator) != null } }?.joinToString { Names.quotedBody(part, it) }
    val said = named?.let { "$it ${if (one) "is" else "are"} not there for it to act on" }
        ?: if (one) "a volume it is set to act on is no longer there" else "volumes it is set to act on are no longer there"
    return Problem(said, remedy = "act on volumes that are there, or restore what made these")
}

/** A shell with nothing to hollow: none of the faces it opens is there, and it names no volume. */
internal val NOTHING_TO_HOLLOW =
    Problem("none of the faces it opens is there, and it names no volume to hollow", remedy = "pick a face to open, or a volume")
