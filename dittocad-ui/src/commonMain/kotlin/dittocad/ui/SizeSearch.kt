package dittocad.ui

import dittocad.code.kotlin.KotlinScripts
import dittocad.model.document.Document
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * A size of a feature that failed, searched for where it holds: from a value it holds at towards the one it failed at,
 * as far as it goes, as each value written on a grid of [step] makes the feature hold. Each value is tried by evaluating
 * the part with it, by an evaluator of the search's own, aside, so the window never waits; the size written back is one
 * that was tried and held, never one guessed. Where the feature holds at no value tried, the cause is not its size.
 */
internal class SizeSearch(
    private val document: Document,
    private val part: PartId,
    val feature: FeatureId,
    private val step: Double,
    val with: (FeatureDefinition, Double) -> FeatureDefinition,
) {
    private val evaluator = Evaluator(scripts = KotlinScripts(), tasks = SideBySide)

    /** Whether the feature holds with its size at [value]. */
    private fun holds(value: Double): Boolean {
        val tried = document.updatingPart(part) { edited ->
            edited.updating(feature) { current -> current.copy(definition = with(current.definition, value)) }
        }
        val evaluation = evaluator.evaluate(tried, part)
        return evaluation.outcomes[feature] !is FeatureOutcome.Failed && evaluation.problems.none { it.feature == feature }
    }

    /**
     * The value furthest from [holding] towards [failing] at which the feature holds, where it holds at [holding]; with
     * no [holding] known, the first of [failing] halved, and halved again, up to [HALVINGS] times, that holds. Null where
     * none holds.
     */
    fun search(holding: Double?, failing: Double): Double? {
        val held = holding?.takeIf(::holds) ?: generateSequence(failing / 2) { it / 2 }.take(HALVINGS).map(::onGrid)
            .firstOrNull { it != 0.0 && holds(it) } ?: return null
        // Steps along the grid from where it holds (none failing yet known) to where it failed, bisected.
        var good = 0L
        var bad = ((failing - held) / step).roundToLong()
        while (abs(bad - good) > 1) {
            val middle = (good + bad) / 2
            if (holds(held + middle * step)) good = middle else bad = middle
        }
        return held + good * step
    }

    private fun onGrid(value: Double) = (value / step).roundToLong() * step

    private companion object {
        const val HALVINGS = 12
    }
}

/**
 * Searches as [search] does, aside, from [holding] towards [failing], and writes the value found, or, where none holds,
 * says so with [noneHolds].
 */
internal fun Session.searchSize(search: SizeSearch, holding: Double?, failing: Double, noneHolds: String) {
    evaluations.runAside({ search.search(holding, failing) ?: Double.NaN }) { found ->
        if (found.isNaN()) {
            view.announce(noneHolds)
        } else {
            update(search.feature) { it.copy(definition = search.with(it.definition, found)) }
        }
    }
}
