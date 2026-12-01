package dittocad.ui

import dittocad.code.kotlin.KotlinScripts
import dittocad.model.document.Document
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.roundToLong

/**
 * A size of a feature that failed, searched for where it holds: from a value it holds at towards the one it failed at,
 * as far as it goes, as each value written on a grid of [step] makes the feature hold. Each value is tried by evaluating
 * the part with it, aside, so the window never waits; the size written back is one that was tried and held, never one
 * guessed. Where the feature holds at no value tried, the cause is not its size.
 *
 * The first value is tried by an evaluator of the search's own; every later one by one of [width] evaluators each
 * starting where that one stands ([Evaluator.lending]), [width] values side by side at a time: each round parts what is
 * left [width] + 1 ways rather than two, so a search takes a few rounds of one evaluation each. The window gives it as
 * many as may work behind it side by side ([Evaluations.behindWidth]): each try is a whole fillet made and checked.
 */
internal class SizeSearch(
    private val document: Document,
    private val part: PartId,
    val feature: FeatureId,
    private val step: Double,
    private val width: Int,
    val with: (Feature, Double) -> Feature,
) {
    private val first = Evaluator(scripts = KotlinScripts(), tasks = SideBySide)

    // Those lent what the first made, made once it has tried a value: one for each value tried side by side.
    private val lent by lazy { List(width) { first.lending(KotlinScripts()) }.also { lentMade = true } }

    /** How many rounds of values tried side by side the search has taken, besides the first value tried alone. */
    var rounds = 0
        private set

    /** How many steps of the part the search's evaluators have made, all told. */
    val computations: Int get() = first.computations + (if (lentMade) lent.sumOf { it.computations } else 0)

    private var lentMade = false

    /** Whether the feature holds with its size at [value], evaluated by [evaluator]. */
    private fun holds(value: Double, evaluator: Evaluator = first): Boolean {
        val tried = document.updatingPart(part) { edited ->
            edited.updating(feature) { current -> with(current, value) }
        }
        val evaluation = evaluator.evaluate(tried, part)
        return evaluation.outcomes[feature] !is FeatureOutcome.Failed && evaluation.problems.none { it.feature == feature }
    }

    /** Whether the feature holds at each of [values], tried side by side. */
    private fun eachHolds(values: List<Double>): List<Boolean> {
        rounds++
        // One at a time, the search's own evaluator, which carries on what it made last, tries each.
        if (width == 1) return values.map { holds(it) }
        return inParallel(values.indices.toList()) { holds(values[it], lent[it]) }
    }

    /**
     * The value furthest from [holding] towards [failing] at which the feature holds, where it holds at [holding]; with
     * no [holding] known, the first of [failing] halved, and halved again, up to [HALVINGS] times, that holds. Null where
     * none holds.
     */
    fun search(holding: Double?, failing: Double): Double? {
        val halvings = generateSequence(failing / 2) { it / 2 }.take(HALVINGS).map(::onGrid).filter { it != 0.0 }.toList()
        val (held, failed) = bracket(holding, failing, halvings) ?: return null
        // Steps along the grid from where it holds towards where it failed, up or down, parted [width] + 1 ways a round.
        val way = if (failed < held) -step else step
        var good = 0L
        var bad = ((failed - held) / way).roundToLong()
        while (bad - good > 1) {
            val span = bad - good
            val tried = (1..width).map { good + span * it / (width + 1) }.filter { it in (good + 1) until bad }.distinct()
            val holds = eachHolds(tried.map { held + it * way })
            val firstFailing = holds.indexOfFirst { !it }
            if (firstFailing >= 0) bad = tried[firstFailing]
            tried.take(if (firstFailing >= 0) firstFailing else tried.size).lastOrNull()?.let { good = it }
        }
        return held + good * way
    }

    /**
     * A value the feature holds at, and the least value above it tried that it fails at: [holding] and [failing] where
     * it holds at [holding]; else the first of [halvings], tried [width] at a time, that holds, and the one before it.
     */
    private fun bracket(holding: Double?, failing: Double, halvings: List<Double>): Pair<Double, Double>? {
        if (holding != null && holds(holding)) return holding to failing
        // The first value tried is tried alone: those lent what it makes start where it stands.
        val rest = if (holding == null) {
            val one = halvings.firstOrNull() ?: return null
            if (holds(one)) return one to failing
            halvings.drop(1)
        } else {
            halvings
        }
        var above = if (holding == null) halvings.first() else failing
        for (round in rest.chunked(width)) {
            val holds = eachHolds(round)
            val at = holds.indexOf(true)
            if (at >= 0) return round[at] to (round.getOrNull(at - 1) ?: above)
            above = round.last()
        }
        return null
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
    // Said at once, as each try is a whole part made again: a fix pressed never looks as if nothing happened.
    view.announce(SIZE_SEARCHING)
    evaluations.runAside({ search.search(holding, failing) ?: Double.NaN }) { found ->
        if (found.isNaN()) {
            view.announce(noneHolds)
        } else {
            update(search.feature) { search.with(it, found) }
            view.announce(SIZE_FOUND)
        }
    }
}

/** What a fix that searches for a size says as it starts, and as it writes back the size found. */
const val SIZE_SEARCHING = "Trying sizes until it holds"
const val SIZE_FOUND = "Set to the furthest size that holds"
