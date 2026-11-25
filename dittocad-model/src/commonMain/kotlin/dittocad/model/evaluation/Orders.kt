package dittocad.model.evaluation

import dittocad.model.document.BlendFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceRotation
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature

/**
 * The order of each scope of a part as last worked out ([scopeOrder]), kept while nothing that decides it is another:
 * the part's elements, and of every step that takes a place in it what it is, where it stands and what it reads, less
 * its sizes, which no order reads. So a size dragged, a parameter given another value or an evaluation that changes
 * nothing works no order out again, which costs the more the more a part holds: each step is weighed against every
 * step before it.
 */
internal class Orders(private val did: Did = Did()) {
    private class Kept(
        val elements: List<Element>,
        val active: List<Feature>,
        val also: List<Pair<List<FeatureId>, List<FaceLink>>>,
        val order: ScopeOrder,
        val flips: Map<OrderStep, List<OrderStep>>,
    )

    private val kept = HashMap<ElementId?, Kept>()

    // The scopes asked about since they were last taken: those one evaluation went through.
    private val asked = HashSet<ElementId?>()

    /**
     * The order of each scope asked about since this was last asked, by scope: those the evaluation that ends here
     * went by, each the very one it was while nothing that decides it is another.
     */
    fun taken(): Map<ElementId?, ScopeOrder> =
        asked.mapNotNull { scope -> kept[scope]?.let { scope to it.order } }.toMap().also { asked.clear() }

    /** The order scope [element] of [part] goes in, as [scopeOrder] gives it. */
    fun of(
        part: Part,
        element: ElementId?,
        alsoNeeds: (Feature) -> List<FeatureId>,
        readsShape: (Feature) -> List<FaceLink> = { emptyList() },
    ): ScopeOrder {
        asked += element
        val active = part.features.filter { !it.suppressed && it.takesAPlace }
        val also = active.map { alsoNeeds(it) to readsShape(it) }
        kept[element]?.takeIf { it.elements == part.elements && it.also == also && alike(it.active, active) }?.let { return it.order }
        did.ordersWorked++
        kept.keys.retainAll { it == null || it in part.elementsById }
        return scopeOrder(part, element, alsoNeeds, readsShape).also {
            kept[element] =
                Kept(part.elements, active, also, it, scopeFlips(part, element, alsoNeeds, it, readsShape))
        }
    }

    /** The steps of scope [element] the priorities there put past others, as last worked out with its order ([scopeFlips]). */
    fun flipsOf(element: ElementId?): Map<OrderStep, List<OrderStep>> = kept[element]?.flips.orEmpty()

    /** The order of scope [element] as last worked out; empty where none was. */
    fun stepsOf(element: ElementId?): List<OrderStep> = kept[element]?.order?.steps.orEmpty()

    private fun alike(before: List<Feature>, now: List<Feature>): Boolean =
        before.size == now.size && before.indices.all { before[it] === now[it] || before[it].standing() == now[it].standing() }
}

/**
 * All of a step that could decide where it goes in order: itself less its name, its materials, where its sizes are
 * written and the sizes themselves of the kinds dragged and typed most. Anything else about it counts, read or not.
 */
private fun Feature.standing(): Feature =
    copy(name = "", definition = definition.unsized(), sizesAt = emptyMap(), material = null, faceMaterials = emptyMap())

private fun FeatureDefinition.unsized(): FeatureDefinition = when (this) {
    is ExtrudeFeature -> copy(
        profile = when (profile) {
            is ProfileDefinition.Rectangle -> ProfileDefinition.Rectangle("", "")
            is ProfileDefinition.Circle -> ProfileDefinition.Circle("")
            else -> profile
        },
        distance = "",
        origin = emptyList(),
    )
    is BlendFeature -> copy(size = "", second = "", forks = forks.map { it.copy(size = "", second = "") })
    is FaceMoveFeature -> copy(distance = "", rotations = rotations.map { it.copy(angle = "") })
    is ShellFeature -> copy(thickness = "")
    is DraftFeature -> copy(angle = "", origin = emptyList())
    else -> this
}

/**
 * What a part's evaluator did rather than kept, counted over its life, for what an edit costs to be held to in tests
 * that count and never time: elements and sketches computed, sketches drawn on their planes, results held against
 * every volume, and orders worked out.
 */
internal class Did {
    var computations = 0
    var ahead = 0
    var builtAhead = 0
    var sketchesDrawn = 0
    var resultsChecked = 0
    var ordersWorked = 0
    var targetsTold = 0
}
