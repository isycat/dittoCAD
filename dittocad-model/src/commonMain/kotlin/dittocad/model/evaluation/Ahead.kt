package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.TargetMode

/**
 * Steps of a part that read nothing of its other steps, and the part cut down to them and to the sketches and
 * construction geometry they read: evaluated on its own, it makes of them what the whole part makes of them, for as
 * long as no other step's volume reaches theirs.
 */
internal class Chain(val steps: List<Feature>, val part: Part)

/**
 * How a part's steps fall into chains that can be made side by side before the part is evaluated in order (plan,
 * evaluation gap 3). What a chain made apart is kept by what its computation saw of the volumes, as every result is,
 * so the evaluation in order takes it only where that holds among all the part's volumes: a chain wrongly taken to
 * stand apart costs its work and changes nothing made.
 */
internal object Ahead {
    /**
     * [part]'s chains, each of the steps that read one another: by what they name ([Feature.dependencies]) and by the
     * faces their sketches lie on and use, which [makers] gives. Null where making them apart is not built or saves
     * nothing: a part with elements, linked copies, scripts, files, cutting planes or extrusions without end, which
     * read every volume there; one whose steps are fewer than [MIN_STEPS]; one with a step [known] from an evaluation
     * before, whose results are kept already; or one whose steps all read one another.
     */
    fun chainsOf(part: Part, makers: (Feature) -> List<FeatureId>, known: (FeatureId) -> Boolean): List<Chain>? {
        val live = part.features.filterNot { it.suppressed }
        val steps = live.filter { it.takesAPlace }
        val apart = part.elements.isEmpty() && steps.size >= MIN_STEPS && live.all(::standsApart) && steps.none { known(it.id) }
        if (!apart) return null
        val at = steps.withIndex().associate { (index, step) -> step.id to index }
        val chain = IntArray(steps.size) { it }
        steps.forEachIndexed { index, step ->
            (step.dependencies() + makers(step) + step.volumesNamed()).mapNotNull(at::get).forEach { chain.join(index, it) }
        }
        return steps.indices.groupBy(chain::rootOf).values.takeIf {
            it.size > 1
        }?.map { members -> together(part, members.map(steps::get)) }
    }

    /**
     * Which of [chains] are to be made together after all, each as its place in them: those where a volume one acts
     * with on whatever it meets, as [made] of it apart, reaches into the box of a volume another made, within
     * [linear]. Chains no volume of another reaches stand alone.
     */
    fun meeting(chains: List<Chain>, made: List<Evaluation>, linear: Double): List<List<Int>> {
        val solids = made.flatMapIndexed { index, evaluation ->
            evaluation.featureBodies.values.flatMap { it.values }.filterNot { it.isEmpty }.map { index to it.bounds }
        }
        val tools = chains.flatMapIndexed { index, chain ->
            chain.steps.filter { it.scope?.mode == TargetMode.INFERRED }
                .mapNotNull { step -> made[index].tools[step.id]?.takeUnless { it.isEmpty }?.let { index to it.bounds } }
        }
        val group = IntArray(chains.size) { it }
        tools.forEach { (acting, tool) ->
            solids.forEach { (holding, solid) -> if (reaches(tool, solid, linear)) group.join(acting, holding) }
        }
        return chains.indices.groupBy(group::rootOf).values.toList()
    }

    /** [steps] of [part] as one chain, in the part's order, with what they read that takes no place among them. */
    fun together(part: Part, steps: List<Feature>): Chain {
        val sketches = HashSet<FeatureId>()
        val reading = ArrayDeque(steps.flatMap { it.definition.sketchesRead })
        while (reading.isNotEmpty()) {
            val sketch = reading.removeFirst()
            if (sketches.add(sketch)) (part.featureOrNull(sketch)?.definition as? SketchFeature)?.sketch?.parent?.let(reading::add)
        }
        val own = steps.mapTo(HashSet()) { it.id }
        val placed = { feature: Feature -> feature.definition is ConstructionFeature && !feature.takesAPlace }
        val held = part.features.filter { it.id in own || it.id in sketches || placed(it) }
        return Chain(held.filter { it.id in own }, part.copy(features = held))
    }

    private fun reaches(tool: Aabb, solid: Aabb, linear: Double) = tool.overlaps(solid, linear)

    /** The features that made the volumes [this] names outside what [Feature.dependencies] reads: one repeated whole, those kept out. */
    private fun Feature.volumesNamed(): List<FeatureId> =
        (listOfNotNull(definition.repeatedBody) + definition.bodiesRead + scope?.exclude.orEmpty()).map { it.creator }

    /**
     * Whether what [feature] makes can be made in a part cut down to its chain: it lies in no element, is no linked
     * copy, and reads the volumes there one by one or by a box they keep clear of, never all of them together.
     */
    private fun standsApart(feature: Feature): Boolean = feature.element == null && feature.link == null &&
        when (val definition = feature.definition) {
            is CodeFeature, is PlaneCutFeature -> false
            is ImportedFeature -> !definition.fromFile
            is ConstructionFeature -> definition.cutting == null
            is ExtrudeFeature -> definition.extent !is Extent.ThroughAll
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
