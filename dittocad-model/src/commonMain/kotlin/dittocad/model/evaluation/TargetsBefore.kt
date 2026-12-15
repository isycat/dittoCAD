package dittocad.model.evaluation

import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/**
 * The volumes each feature acted on before an edit elsewhere changed them: a cut that meets another volume once a block
 * is moved into it, or meets one no more once it is moved away, though nobody edited the cut. Its row says so, until its
 * volumes are those again or the feature itself is edited. Edits made one after another, as the steps of a drag are,
 * are held against what the feature acted on before the first of them.
 */
data class TargetsBefore(private val before: Map<FeatureId, List<BodyId>> = emptyMap()) {
    /**
     * These, after an edit that made [part] of [previousPart] and [now] of [previous]: each feature whose volumes the edit
     * changed, unless the edit changed the feature itself, keeps what it acted on before; one acting on those again, or
     * edited, or gone, keeps none.
     */
    fun after(previousPart: Part, previous: Evaluation, part: Part, now: Evaluation): TargetsBefore {
        if (now === previous) return this
        // Read once per feature, unsorted: each step of a drag asks this. Where the volumes joined are those joined
        // before, a feature whose outcome is the very one it was, neither replaced nor added, acts on what it did: of an
        // evaluation that went on from a later step, or took the steps after the edited one as they stood, only the steps
        // it made anew are read.
        val shared = now.outcomes.leadSharedWith(previous.outcomes)?.takeIf { now.joins == previous.joins }
        val changed = (shared?.let { it.replaced + it.after.keys } ?: now.outcomes.keys).filter { feature ->
            now.seen(now.targetsOf(feature)?.targets.orEmpty(), previous) !=
                now.seen(previous.targetsOf(feature)?.targets.orEmpty(), previous)
        }
        if (changed.isEmpty() && before.isEmpty()) return this
        val next = LinkedHashMap(before)
        for (feature in changed) {
            if (feature !in next) next[feature] = previous.targetsOf(feature)?.targets.orEmpty()
        }
        next.keys.retainAll { feature ->
            val was = previousPart.featureOrNull(feature)
            val current = part.featureOrNull(feature)
            val edited = current == null || was == null || was.definition != current.definition || was.suppressed != current.suppressed
            !edited && now.seen(now.targetsOf(feature)?.targets.orEmpty(), previous) != now.seen(next[feature].orEmpty(), previous)
        }
        return if (next == before) this else TargetsBefore(next)
    }

    /** How the volumes [feature] acts on in [now] differ from those it acted on before edits elsewhere; null where they do not. */
    fun changeOf(feature: FeatureId, now: Evaluation): TargetChange? {
        val was = before[feature] ?: return null
        val acts = now.seen(now.targetsOf(feature)?.targets.orEmpty())
        val had = now.seen(was)
        return TargetChange(feature, (acts - had).toList(), (had - acts).toList()).takeIf { it.gained.isNotEmpty() || it.lost.isNotEmpty() }
    }

    /** Whether no feature's volumes were changed by an edit elsewhere. */
    fun isEmpty(): Boolean = before.isEmpty()
}

/**
 * [bodies] as one composite's Combine children see them: each taken into another, in this evaluation or in [also], as
 * the one it was taken into. Grouping volumes that meet joins them; what acted on them acts on the one solid, which is
 * no change of what it acts on.
 */
private fun Evaluation.seen(bodies: List<BodyId>, also: Evaluation? = null): Set<BodyId> =
    bodies.mapTo(LinkedHashSet()) { id -> keeperOf(id) ?: also?.keeperOf(id) ?: id }

/** The volume [id] was taken into by a composite's Combine children; null where it was not. */
private fun Evaluation.keeperOf(id: BodyId): BodyId? =
    joins.values.firstNotNullOfOrNull { kept -> kept.entries.firstOrNull { id in it.value }?.key }
