package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.TargetMode
import kotlin.math.abs

/**
 * Steps of a part that read nothing of its other steps, and the part cut down to them and to the sketches and
 * construction geometry they read: evaluated on its own, it makes of them what the whole part makes of them, for as
 * long as no other step's volume reaches theirs. One that [waits] makes no volume of its own and acts with whatever it
 * meets, which is not known yet: made alone it would meet nothing, so it is made among the volumes the others made.
 */
internal class Chain(val steps: List<Feature>, val part: Part, val waits: Boolean = false, val kept: Boolean = false) {
    /** This chain, [kept] as the last evaluation not passing made it or not. */
    fun keeping(kept: Boolean) = Chain(steps, part, waits, kept)

    /**
     * Whether this chain is the one [steps] of [whole] make, that [waits] or not: its steps the very same, every feature
     * it holds besides, a sketch they read, the very one [whole] has, and the part's own values and links as [whole]'s.
     */
    fun standsFor(whole: Part, steps: List<Feature>, waits: Boolean): Boolean =
        this.waits == waits && this.steps.size == steps.size && this.steps.indices.all { this.steps[it] === steps[it] } &&
            part.features.all { whole.featureOrNull(it.id) === it } && sameOwn(whole)

    // The part's own values, what it is linked to and whether it is reflected: all a chain carries of the part but its steps.
    private fun sameOwn(whole: Part) = part.id == whole.id && part.parameters == whole.parameters && part.link == whole.link &&
        part.from == whole.from && part.reflected == whole.reflected
}

/**
 * A part as the last evaluation not passing found it, and what each of its steps met as last made: what tells the
 * chains an edit changed, made ahead again, from those it left as they were, which the evaluation in order makes from
 * what is kept.
 */
internal class Since {
    // The part as last found, looked up feature by feature: no map of its features made again for each evaluation.
    private var last: Part? = null
    private var values = emptyMap<String, String>()

    /** The makers of the volumes each step met as it was last made ([makersMet]). */
    var met = emptyMap<FeatureId, Set<FeatureId>>()
        private set

    /** The chains last found, by their first step: one whose steps are the very same is not made again ([Ahead.chainsOf]). */
    var chains = emptyMap<FeatureId, Chain>()

    /** Keeps [met], the makers of the volumes each step met as an evaluation just made it. */
    fun made(met: Map<FeatureId, Set<FeatureId>>) {
        this.met = met
    }

    /**
     * Whether [part], its parameters' values [now], changed at most one of its features since it was last found, the last
     * one made or taken away among them, and nothing else: then at most one chain changed, which is made in order as soon, and no chain need be found. Kept as
     * found when so. Each feature is compared by place, none looked up.
     */
    fun oneChanged(part: Part, now: Map<String, String>): Boolean {
        val was = last ?: return false
        if (values != now || was.elements != part.elements) return false
        var changed = abs(was.features.size - part.features.size)
        for (place in 0 until minOf(was.features.size, part.features.size)) {
            if (was.features[place] !== part.features[place] && was.features[place] != part.features[place]) changed++
            if (changed > 1) return false
        }
        if (changed > 1) return false
        last = part
        return true
    }

    /**
     * [chains] of [part], whose parameters have [now] the values written there, each kept where nothing it holds
     * changed since: no feature or element of it, nor the value of a parameter one of them reads ([namesRead]). Null
     * where fewer than two changed: one alone is made in order as soon. [part] is then the one found last.
     */
    fun edited(part: Part, now: Map<String, String>, chains: List<Chain>, namesRead: (Feature) -> Set<String>): List<Chain>? {
        val read = { feature: Feature -> (feature.definition as? SketchFeature)?.let { namesIn(it.sketch) } ?: namesRead(feature) }
        // What each feature reads is asked only where a value changed: an edit of one feature leaves every value as it was.
        val valuesChanged = values != now
        val was = last
        val changed = { chain: Part ->
            chain.features.any { feature ->
                val before = was?.featureOrNull(feature.id)
                (before !== feature && before != feature) || (valuesChanged && read(feature).any { values[it] != now[it] })
            } ||
                chain.elements.any { was?.elementsById?.get(it.id) != it }
        }
        val edited = chains.map { it.keeping(!changed(it.part)) }.takeIf { all -> all.count { !it.kept } > 1 }
        last = part
        values = now
        return edited
    }
}

/**
 * How a part's steps fall into chains that can be made side by side before the part is evaluated in order (plan,
 * evaluation gap 3). What a chain made apart is kept by what its computation saw of the volumes, as every result is,
 * so the evaluation in order takes it only where that holds among all the part's volumes: a chain wrongly taken to
 * stand apart costs its work and changes nothing made.
 */
internal object Ahead {
    /**
     * [part]'s chains, each of the steps that read one another: by what they name ([Feature.dependencies]), by the
     * faces their sketches lie on and use, which [makers] gives, and by the makers of the volumes each met when last
     * made, which [met] gives where it was; or, of a part with elements, each element of the part
     * itself with all within it, which is made on its own volumes alone unless it is one of [reaching] out. Null where
     * making them apart saves nothing: one whose steps made ahead are fewer than [MIN_STEPS], scripts, cutting planes
     * and what follows them being left to the evaluation in order ([leftToOrder]); or one whose steps all read one
     * another. Which of them are made ahead, those an edit changed, the evaluator chooses.
     */
    fun chainsOf(
        part: Part,
        makers: (Feature) -> List<FeatureId>,
        reaching: Set<ElementId>,
        met: (FeatureId) -> Set<FeatureId>?,
        before: Map<FeatureId, Chain> = emptyMap(),
    ): List<Chain>? {
        val live = part.features.filterNot { it.suppressed }
        if (part.elements.isNotEmpty()) return elementsOf(part, live, reaching)
        val inOrder = leftToOrder(live, makers)
        val steps = live.filter { it.takesAPlace && it.id !in inOrder }
        if (steps.size < MIN_STEPS) return null
        val at = steps.withIndex().associate { (index, step) -> step.id to index }
        val chain = IntArray(steps.size) { it }
        steps.forEachIndexed { index, step ->
            (step.reads(makers) + met(step.id).orEmpty()).mapNotNull(at::get).forEach { chain.join(index, it) }
        }
        return steps.indices.groupBy(chain::rootOf).values.takeIf {
            it.size > 1
        }?.map { members ->
            members.map(steps::get).let { held ->
                val waits = waits(held, met)
                before[held.first().id]?.takeIf { it.standsFor(part, held, waits) } ?: together(part, held, waits = waits)
            }
        }
    }

    /**
     * Whether [steps] make no volume of their own and one of them acts with whatever it meets, which it was never made
     * among yet ([met]): made apart from the volumes it meets, it would meet none.
     */
    private fun waits(steps: List<Feature>, met: (FeatureId) -> Set<FeatureId>?): Boolean =
        steps.none { it.definition.operation == Operation.NewBody } &&
            steps.any { it.scope?.mode == TargetMode.INFERRED && met(it.id) == null }

    /**
     * The groups of [waiting], by their places there, to be made again together: those whose steps met a volume made
     * by the same step, as [met] tells of each, so that what one leaves of it the other may meet as the order has it.
     */
    fun meeting(waiting: List<Chain>, met: List<Map<FeatureId, Set<FeatureId>>>): List<List<Int>> {
        val group = IntArray(waiting.size) { it }
        val firstToMeet = LinkedHashMap<FeatureId, Int>()
        waiting.forEachIndexed { index, chain ->
            chain.steps.flatMap { met[index][it.id].orEmpty() }.forEach { maker ->
                firstToMeet[maker]?.let { group.join(it, index) } ?: firstToMeet.put(maker, index)
            }
        }
        return waiting.indices.groupBy(group::rootOf).values.filter { it.size > 1 }
    }

    /**
     * The steps of [live] left to the evaluation in order: those that do not stand apart (a script, a cutting plane),
     * what reads one of them, and, once one that may change the volumes there is listed, every step listed after it,
     * which may wait for it in order. A script that only makes a volume of its own changes none.
     */
    private fun leftToOrder(live: List<Feature>, makers: (Feature) -> List<FeatureId>): Set<FeatureId> {
        val left = LinkedHashSet<FeatureId>()
        var changed = false
        live.forEach { feature ->
            val reading = feature.reads(makers) + feature.definition.sketchesRead
            if (changed || !standsApart(feature) || reading.any { it in left }) left += feature.id
            if (!standsApart(feature) && changesVolumes(feature)) changed = true
        }
        return left
    }

    /** What [this] reads of the part's other steps: what it names, the makers of the faces it uses, the volumes it names, its source. */
    private fun Feature.reads(makers: (Feature) -> List<FeatureId>): List<FeatureId> =
        makers(this).let { faces -> if (faces.isEmpty()) readsApart else readsApart + faces }

    /** Whether [feature] may change volumes other steps make: all but a script making a volume of its own and a sketch. */
    private fun changesVolumes(feature: Feature): Boolean = when (val definition = feature.definition) {
        is CodeFeature -> definition.operation != Operation.NewBody
        is SketchFeature -> false
        else -> true
    }

    /**
     * The elements of [part] itself that can be made ahead, each a chain of the steps within it: one that neither it nor
     * any within it is a linked copy or reaches out, whose features stand apart and read nothing held in another
     * element. Null where fewer than two are, or their steps are fewer than [MIN_STEPS].
     */
    private fun elementsOf(part: Part, live: List<Feature>, reaching: Set<ElementId>): List<Chain>? =
        part.elements.filter { it.parent == null }.mapNotNull { top ->
            val inside = part.within(top.id)
            val held = live.filter { it.element in inside }
            val alone = part.elements.none { it.id in inside && (it.link != null || it.id in reaching) } && held.all(::standsApart) &&
                held.all { copy -> copy.sourceRead().all { part.featureOrNull(it)?.element in inside } }
            held.filter { it.takesAPlace }.takeIf { steps -> alone && steps.isNotEmpty() }
                ?.let {
                    together(part, it, inside)
                }?.takeIf { chain -> chain.part.features.all { it.element == null || it.element in inside } }
        }.takeIf { chains -> chains.size > 1 && chains.sumOf { it.steps.size } >= MIN_STEPS }

    /**
     * What is to be made again once each of [chains] is [made] alone, each with the places among [chains] of what it
     * is made from and the box of the other chains' volumes about each of its steps: the chains to be made together
     * after all, where a volume one acts with on whatever it meets reaches into the box of a volume another made,
     * within [linear]; and a chain with a step that runs through everything, which made alone ran only through its own.
     * A step that runs through everything reaches as far as all the volumes do, along its axis; the volumes about a
     * step are those the steps listed before it made, as they were made alone.
     */
    fun again(
        part: Part,
        chains: List<Chain>,
        made: List<Evaluation>,
        linear: Double,
    ): List<Triple<Chain, List<Int>, (FeatureId) -> Aabb?>> {
        // An element is made on its own volumes alone: what another made changes nothing of it.
        if (part.elements.isNotEmpty()) return emptyList()
        val listed = part.features.withIndex().associate { (index, feature) -> feature.id to index }
        val solids = made.flatMapIndexed { index, evaluation ->
            evaluation.featureBodies.flatMap { (step, bodies) ->
                bodies.values.filterNot { it.isEmpty }.map { Solid(index, listed.getValue(step), it.bounds) }
            }
        }
        val all = solids.map { it.box }.reduceOrNull(Aabb::union)
        val through = chains.map { chain -> chain.steps.filter { runsThrough(it, part) }.mapTo(LinkedHashSet()) { it.id } }
        val group = IntArray(chains.size) { it }
        chains.forEachIndexed { index, chain ->
            chain.steps.filter { it.scope?.mode == TargetMode.INFERRED }.forEach { step ->
                val tool = made[index].tools[step.id]?.takeUnless { it.isEmpty }?.bounds ?: return@forEach
                val reach = if (step.id in through[index] && all != null) stretched(tool, axisOf(step, made[index]), all) else tool
                solids.forEach { if (reach.overlaps(it.box, linear)) group.join(index, it.chain) }
            }
        }
        return chains.indices.groupBy(group::rootOf).values.filter { met ->
            met.size > 1 || met.any { through[it].isNotEmpty() }
        }.map { met ->
            val own = met.toSet()
            val around = { step: FeatureId ->
                val at = listed.getValue(step)
                solids.filter { it.chain !in own && it.listed < at }.map { it.box }.reduceOrNull(Aabb::union)
            }
            Triple(if (met.size == 1) chains[met.single()] else together(part, met.flatMap { chains[it].steps }), met, around)
        }
    }

    /** The box of a volume the step [listed] at that place made, in the chain at [chain]. */
    private class Solid(val chain: Int, val listed: Int, val box: Aabb)

    /** Whether [step] acts with a volume that runs through everything there: an extrusion without end, or a copy of one. */
    private fun runsThrough(step: Feature, part: Part): Boolean =
        generateSequence(step) { it.definition.repeated?.let(part::featureOrNull) }.take(part.features.size)
            .any { (it.definition as? ExtrudeFeature)?.extent is Extent.ThroughAll }

    /** The way [step]'s extrusion without end runs, as [made] placed its sketch; null where that is not told, as of a copy. */
    private fun axisOf(step: Feature, made: Evaluation): Vec3? {
        val definition = step.definition as? ExtrudeFeature ?: return null
        return when (val profile = definition.profile) {
            is ProfileDefinition.Sketched -> made.sketches[profile.sketch]?.frame?.z
            is ProfileDefinition.Drawn -> frameOn(definition.plane, Vec3.ZERO).z
            else -> null
        }
    }

    /** [tool] carried along [axis] both ways across [all], or every way where no axis is told: the box of where it may reach. */
    private fun stretched(tool: Aabb, axis: Vec3?, all: Aabb): Aabb {
        val across = tool.union(all).let { (it.max - it.min).length }
        val ways = axis?.let { listOf(it * across, it * -across) } ?: listOf(Vec3(across, across, across), Vec3(-across, -across, -across))
        return ways.fold(tool) { box, by -> box.union(Aabb(tool.min + by, tool.max + by)) }
    }

    /**
     * [steps] of [part] as one chain, in the part's order, with what they read that takes no place among them and the
     * [elements] they lie in; one that [waits], as [Chain.waits] tells.
     */
    fun together(part: Part, steps: List<Feature>, elements: Set<ElementId> = emptySet(), waits: Boolean = false): Chain {
        val sketches = LinkedHashSet<FeatureId>()
        val reading = ArrayDeque(steps.flatMap { it.definition.sketchesRead })
        while (reading.isNotEmpty()) {
            val sketch = reading.removeFirst()
            if (sketches.add(sketch)) (part.featureOrNull(sketch)?.definition as? SketchFeature)?.sketch?.parent?.let(reading::add)
        }
        // Its steps and the sketches they read, in the part's order: found among them, never among all the part's features.
        val held = (steps + sketches.mapNotNull(part::featureOrNull)).distinctBy { it.id }.sortedBy { part.featurePlaces[it.id] }
        val own = steps.mapTo(LinkedHashSet()) { it.id }
        val chain = part.copy(features = held, elements = part.elements.filter { it.id in elements })
        return Chain(held.filter { it.id in own }, chain, waits)
    }

    /** The features that made the volumes [this] names outside what [Feature.dependencies] reads: one repeated whole, those kept out. */
    fun Feature.volumesNamed(): List<FeatureId> =
        (listOfNotNull(definition.repeatedBody) + definition.bodiesRead + scope?.exclude.orEmpty()).map { it.creator }

    /** The feature a linked copy is made as, kept in its chain so the copy is made as its source and stands where it does. */
    fun Feature.sourceRead(): List<FeatureId> = listOfNotNull(link?.source)

    /**
     * Whether what [feature] makes can be made in a part cut down to its chain: it reads the volumes there one by one or
     * by a box they keep clear of, never all of them together.
     */
    private fun standsApart(feature: Feature): Boolean = when (val definition = feature.definition) {
        is CodeFeature, is PlaneCutFeature -> false
        is ConstructionFeature -> definition.cutting == null
        is SketchFeature -> definition.sketch.texts.isEmpty()
        else -> true
    }

    /** Fewer steps than this are evaluated in order alone: making them apart costs more than it saves. */
    const val MIN_STEPS = 8
}

/** The group [of] is in, where each of these holds the next of its group and the last itself. */
private fun IntArray.rootOf(of: Int): Int = if (this[of] == of) of else rootOf(this[of]).also { this[of] = it }

private fun IntArray.join(one: Int, other: Int) {
    this[rootOf(other)] = rootOf(one)
}
