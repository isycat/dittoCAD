package dittocad.ui

import dittocad.code.kotlin.KotlinScripts
import dittocad.model.document.Document
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.concurrent.Volatile
import kotlin.math.floor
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
    val width: Int,
    /** The features it is made after, and it: only those are made as each value is tried; every feature where null. */
    private val upTo: Set<FeatureId>? = null,
    /** An evaluator that read the part's files: their solids are the search's, none read again. */
    files: Evaluator? = null,
    /** The document as each value makes it, where the value sets something else than [feature]'s own size. */
    private val made: ((Document, Double) -> Document)? = null,
    /** The features that must hold at a value: [feature] alone, unless said. */
    private val holding: Set<FeatureId> = setOf(feature),
    val with: (Feature, Double) -> Feature = { feature, _ -> feature },
) {
    // Made by the search, aside, never on the window's thread as the fix is pressed; let go as it ends, as each holds a
    // copy of what the part is made of.
    private var first: Evaluator? = null

    // Those lent what the first made, made once it has tried a value: one for each value tried side by side.
    private var lent: List<Evaluator>? = null

    // Set from the window's thread once nobody wants what the search finds: each value left is then not tried.
    @Volatile
    private var dropped = false

    init {
        // On the window's thread, as the search is made, while the evaluator lending them evaluates nothing.
        files?.lendFiles(first(), document)
    }

    /** How many rounds of values tried side by side the search has taken, besides the first value tried alone. */
    var rounds = 0
        private set

    /** How many steps of the part the search's evaluators have made, all told, once it has ended. */
    var computations = 0
        private set

    /** Stops the search: nobody wants what it finds, as the document it searches has changed. */
    fun drop() {
        dropped = true
    }

    private fun first(): Evaluator = first ?: Evaluator(scripts = KotlinScripts(), tasks = SideBySide).also { first = it }

    private fun lent(): List<Evaluator> = lent ?: List(width) { first().lending(KotlinScripts()) }.also { lent = it }

    /**
     * Whether the feature holds with its size at [value], evaluated by [evaluator], and where it fails how far short of
     * fitting the kernel measured it; never, once dropped, nothing tried.
     */
    private fun tried(value: Double, evaluator: Evaluator = first()): Tried {
        if (dropped) return Tried(false)
        // Whether the feature holds asks nothing of what is made after it: only it, and what it is made from, are made.
        val tried = (made?.invoke(document, value) ?: document).updatingPart(part) { edited ->
            (if (made == null) edited.updating(feature) { current -> with(current, value) } else edited)
                .let { sized -> upTo?.let { kept -> sized.copy(features = sized.features.filter { it.id in kept }) } ?: sized }
        }
        val evaluation = evaluator.evaluate(tried, part)
        val problem = evaluation.problems.firstOrNull { it.feature in holding }
        return Tried(holding.none { evaluation.outcomes[it] is FeatureOutcome.Failed } && problem == null, problem?.short)
    }

    private fun holds(value: Double, evaluator: Evaluator = first()): Boolean = tried(value, evaluator).holds

    /**
     * The value furthest from [held], where it is known to hold, towards [failing], where it is known to fail, at which it
     * holds, on the grid from [held]: found by halving between them, each value tried alone.
     */
    fun between(held: Double, failing: Double): Double? = try {
        found(held, failing, known = true)
    } finally {
        computations += (first?.computations ?: 0) + lent.orEmpty().sumOf { it.computations }
        first = null
        lent = null
    }

    /** Whether the feature holds at each of [values], tried side by side. */
    private fun eachHolds(values: List<Double>): List<Boolean> = eachTried(values).map { it.holds }

    /** How the feature does at each of [values], tried side by side. */
    private fun eachTried(values: List<Double>): List<Tried> {
        rounds++
        // One at a time, the search's own evaluator, which carries on what it made last, tries each.
        if (width == 1) return values.map { tried(it) }
        val evaluators = lent()
        return inParallel(values.indices.toList()) { tried(values[it], evaluators[it]) }
    }

    /** Whether the feature held at a size tried, and where it failed how far short of fitting it fell, where measured. */
    private class Tried(val holds: Boolean, val short: Double? = null)

    /**
     * The value furthest from [holding] towards [failing] at which the feature holds, where it holds at [holding]; with
     * no [holding] known, the first of [failing] halved, and halved again, up to [HALVINGS] times, that holds. Null where
     * none holds. Where the kernel measured how far [short] of fitting [failing] fell, the size it fits at is aimed for
     * from that first ([guided]): most often found in one round.
     */
    fun search(holding: Double?, failing: Double, short: Double? = null): Double? = try {
        val guide = short?.takeIf { holding == null || holding < failing }?.let { guided(holding, failing, it) }
        guide?.found ?: found(guide?.held ?: holding, guide?.failed ?: failing, known = guide?.held != null && guide.held != holding)
    } finally {
        computations += (first?.computations ?: 0) + lent.orEmpty().sumOf { it.computations }
        first = null
        lent = null
    }

    /**
     * Where a size too large fails short of fitting by a length measured, the size it fits at aimed for: each failure's
     * shortfall, falling to nothing as the size comes down to the largest that fits, carried to nothing along the line
     * through the last two tried (one alone taken as falling as fast as the size), and the value on the grid below that
     * tried with the one next above it. Where the first holds and the next fails, the first is the size found; else the
     * bracket narrowed so far, for the halving search to go on from. It aims again only while each size aimed for that
     * fails cuts the bracket by more than a halving would: aimed no better than that, the halving search does as well.
     */
    private fun guided(holding: Double?, failing: Double, short: Double): Guided {
        val misses = mutableListOf(failing to short)
        var held = holding
        var failed = failing
        var done: Guided? = null
        while (done == null) {
            val guess = aimedBetween(misses, held, failed)
            val tried = guess?.let { aimedFrom(it, failed) }
            when {
                guess == null || tried == null -> done = Guided(held, failed)
                !tried.first.holds -> {
                    // Above the bracket's middle, it narrowed it less than halving it would have.
                    val halfway = ((held ?: 0.0) + failed) / 2
                    failed = guess
                    val measured = tried.first.short
                    if (measured == null || guess > halfway) done = Guided(held, failed) else misses += guess to measured
                }
                else -> {
                    held = guess
                    done = held(guess, failed, tried.second)
                }
            }
        }
        return done
    }

    /** The value on the grid below where [misses] aim, where it lies above [held] and below [failed]; else null. */
    private fun aimedBetween(misses: List<Pair<Double, Double>>, held: Double?, failed: Double): Double? =
        onGridBelow(aimedAt(misses)).takeIf { aimed -> aimed > 0.0 && aimed < failed && (held == null || aimed > held) }

    /** Where [guess] holds: found where the next value on the grid fails, or is [failed]; [next] how it did, where tried. */
    private fun held(guess: Double, failed: Double, next: Tried?): Guided {
        val above = guess + step
        return when {
            above >= failed - step / 2 -> Guided(guess, failed, guess)
            !(next ?: eachTried(listOf(above)).single()).holds -> Guided(guess, above, guess)
            else -> Guided(above, failed)
        }
    }

    /** [guess] tried, with the next value on the grid above it beside it where that is still below [failed]. */
    private fun aimedFrom(guess: Double, failed: Double): Pair<Tried, Tried?> {
        val next = guess + step
        val results = eachTried(if (next < failed - step / 2 && width > 1) listOf(guess, next) else listOf(guess))
        return results.first() to results.getOrNull(1)
    }

    /** The size where the shortfalls of [misses], sizes tried and how far short each fell, come to nothing. */
    private fun aimedAt(misses: List<Pair<Double, Double>>): Double {
        val (size, short) = misses.last()
        val before = misses.getOrNull(misses.size - 2)
        val rate = before?.let { (other, otherShort) -> (otherShort - short) / (other - size) }?.takeIf { it > 0.0 } ?: 1.0
        return size - short / rate
    }

    /** What aiming for the size that fits came to: where it holds and fails, and the size found where it was. */
    private class Guided(val held: Double?, val failed: Double, val found: Double? = null)

    private fun found(holding: Double?, failing: Double, known: Boolean = false): Double? {
        val halvings = generateSequence(failing / 2) { it / 2 }.take(HALVINGS).map(::onGrid).filter { it != 0.0 }.toList()
        val (held, failed) = (if (known && holding != null) holding to failing else bracket(holding, failing, halvings)) ?: return null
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

    private fun onGridBelow(value: Double) = floor(value / step + GRID_SLACK) * step

    private companion object {
        const val HALVINGS = 12

        /** A value a hair under a grid line is on it: a measured shortfall is good to far better than a step. */
        const val GRID_SLACK = 1e-6
    }
}

/**
 * Searches as [search] does, aside, from [holding] towards [failing], and writes the value found, or, where none holds,
 * says so with [noneHolds].
 */
internal fun Session.searchSize(search: SizeSearch, holding: Double?, failing: Double, noneHolds: String, short: Double? = null) {
    // Said at once, as each try is a whole part made again: a fix pressed never looks as if nothing happened.
    view.announce(SIZE_SEARCHING)
    view.fixWorking = search.feature
    evaluations.runAside({ search.search(holding, failing, short) ?: Double.NaN }) { found ->
        sizeFound(search.feature, search.with, found, noneHolds)
    }
}

/**
 * A search for the largest size a fillet or chamfer that failed holds at, begun behind everything else as its failure
 * shows in [document], before anyone asks: "Make it as large as fits" pressed then takes it up where it stands ([takeUp]),
 * most often found already. A search on a large part tries the fillet a dozen times, each made and checked, and as
 * collisions are searched behind too, it took the window most of a minute when begun only as it was pressed.
 */
internal class SizeAhead(val document: Document, private val search: SizeSearch) {
    val feature: FeatureId get() = search.feature

    /** What the size found is written with. */
    val with: (Feature, Double) -> Feature get() = search.with

    /** The size found, NaN where none holds; null until the search ends. */
    var found: Double? = null
        private set

    // What is to be done with what is found once it is, where it was asked for before.
    private var taken: ((Double) -> Unit)? = null

    /** Searches, behind everything else, from [holding] where it is known to hold, towards [failing]. */
    fun searchBehind(evaluations: Evaluations, holding: Double?, failing: Double, short: Double? = null) =
        evaluations.runBehind({ search.search(holding, failing, short) ?: Double.NaN }) { value ->
            found = value
            taken?.invoke(value)
            taken = null
        }

    /** Stops the search: what it finds is not wanted. */
    fun drop() = search.drop()

    fun onFound(take: (Double) -> Unit) {
        found?.let(take) ?: run { taken = take }
    }
}

/**
 * Begins the search for the largest size of the first fillet or chamfer of the open part that failed, behind everything
 * else, as the evaluation of [shown] that failed it is shown at rest; what began for another document or fillet is
 * dropped. Only where there is a thread beside the window's: else it would hold up whatever showed the failure.
 */
internal fun Session.searchSizeAhead(shown: Document) {
    if (!evaluations.hasBesides) return
    val (failed, asked) = part.features.firstNotNullOfOrNull { feature -> blendSizeFailed(feature)?.let { feature to it } }
        ?: (null to null)
    if (sizeAhead?.let { it.document === shown && it.feature == failed?.id } == true) return
    sizeAhead?.takeIf { it.found == null }?.drop()
    sizeAhead = null
    if (failed == null || asked == null) return
    sizeAhead = SizeAhead(shown, blendSearch(failed)).also {
        it.searchBehind(evaluations, lastBuilt(failed, asked), asked, blendShort(failed))
    }
}

/** Writes what [ahead] finds, or says none holds with [noneHolds], as a search begun as the fix is pressed would. */
internal fun Session.takeUp(ahead: SizeAhead, noneHolds: String) {
    if (ahead.found == null) {
        view.announce(SIZE_SEARCHING)
        view.fixWorking = ahead.feature
    }
    ahead.onFound { found ->
        // An edit since leaves what was found standing for a document no longer shown: nothing is written.
        when {
            document === ahead.document -> sizeFound(ahead.feature, ahead.with, found, noneHolds)
            view.fixWorking == ahead.feature -> view.fixWorking = null
        }
    }
}

/** Writes [found], the size found for [feature], by [with], or says none holds with [noneHolds] where it is NaN. */
private fun Session.sizeFound(feature: FeatureId, with: (Feature, Double) -> Feature, found: Double, noneHolds: String) {
    if (view.fixWorking == feature) view.fixWorking = null
    if (found.isNaN()) {
        view.announce(noneHolds)
    } else {
        update(feature) { with(it, found) }
        view.announce(SIZE_FOUND)
    }
}

/** What a fix's button says while it searches aside for [feature]'s size; null while it does not. */
internal fun Session.searchingFor(feature: FeatureId): String? = SIZE_SEARCHING.takeIf { view.fixWorking == feature }

/** What a fix that searches for a size says as it starts, and as it writes back the size found. */
val SIZE_SEARCHING: String get() = Language.spoken.tryingSizesUntilItHolds()
val SIZE_FOUND: String get() = Language.spoken.setToTheFurthestSizeThat()
