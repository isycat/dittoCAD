package dittocad.model.evaluation

import dittocad.model.document.BlendFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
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
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature

/**
 * The order of each scope of a part as last worked out ([scopeOrder]), kept while nothing that decides it is another:
 * the part's elements, and of every step that takes a place in it what it is, where it stands and what it reads, less
 * its sizes, which no order reads. So a size dragged, a parameter given another value or an evaluation that changes
 * nothing works no order out again, which costs the more the more a part holds: each step is weighed against every
 * step before it.
 */
internal class Orders(private val did: Did = Did()) {
    class Kept(
        val elements: List<Element>,
        val active: List<Feature>,
        val also: List<Pair<List<FeatureId>, List<FaceLink>>>,
        val order: ScopeOrder,
        val flips: Map<OrderStep, List<OrderStep>>,
        /** The part the order was last asked for. */
        var part: Part,
    ) {
        /** Each of [active]'s places by its id, the first of an id. */
        val activePlaces: Map<FeatureId, Int> by lazy {
            LinkedHashMap<FeatureId, Int>(2 * active.size)
                .also { places -> for (at in active.indices.reversed()) places[active[at].id] = at }
        }
    }

    private val kept = LinkedHashMap<ElementId?, Kept>()

    // The scopes asked about since they were last taken: those one evaluation went through.
    private val asked = LinkedHashSet<ElementId?>()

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
        edited: Pair<Part, FeatureId>? = null,
        readsShape: (Feature) -> List<FaceLink> = { emptyList() },
    ): ScopeOrder {
        asked += element
        kept[element]?.takeIf { alikeButPlaced(it.elements, part.elements) && it.standsFor(part, edited, alsoNeeds, readsShape) }?.let {
            it.part = part
            return it.order
        }
        val active = part.features.filter { !it.suppressed && it.takesAPlace }
        val also = active.map { alsoNeeds(it) to readsShape(it) }
        did.ordersWorked++
        kept.keys.retainAll { it == null || it in part.elementsById }
        return scopeOrder(part, element, alsoNeeds, readsShape).also {
            kept[element] =
                Kept(part.elements, active, also, it, scopeFlips(part, element, alsoNeeds, it, readsShape), part)
        }
    }

    /** The steps of scope [element] the priorities there put past others, as last worked out with its order ([scopeFlips]). */
    fun flipsOf(element: ElementId?): Map<OrderStep, List<OrderStep>> = kept[element]?.flips.orEmpty()

    /** The order of scope [element] as last worked out; empty where none was. */
    fun stepsOf(element: ElementId?): List<OrderStep> = kept[element]?.order?.steps.orEmpty()

    /**
     * Whether what decides the order this was worked out by is as it was in [part]: each step that takes a place the very
     * same, or alike but for what no order reads, and what each reads besides as it was. Gone through step by step, so
     * keeping the order costs no list of the steps.
     */
    private fun Kept.standsFor(
        part: Part,
        edited: Pair<Part, FeatureId>?,
        alsoNeeds: (Feature) -> List<FeatureId>,
        readsShape: (Feature) -> List<FaceLink>,
    ): Boolean {
        if (edited != null && edited.first === this.part) standsForEdited(part, edited.second, alsoNeeds, readsShape)?.let { return it }
        var at = 0
        val alike = part.features.all { feature ->
            if (feature.suppressed || !feature.takesAPlace) return@all true
            val before = active.getOrNull(at++)
            before != null && (before === feature || before.standing() == feature.standing()) &&
                also[at - 1].let { (needs, shapes) -> needs == alsoNeeds(feature) && shapes == readsShape(feature) }
        }
        return alike && at == active.size
    }
}

/**
 * Whether [part], the part this order was last asked for but for feature [feature], edited, goes in the same order: the
 * feature takes a place as it did, alike but for what no order reads, and reads besides what it did. Every other feature
 * is the one it was, reading what it did, so none is gone through. Null where the feature is or was a sketch: what the
 * features drawing it read is where it lies, which they are gone through for.
 */
private fun Orders.Kept.standsForEdited(
    part: Part,
    feature: FeatureId,
    alsoNeeds: (Feature) -> List<FeatureId>,
    readsShape: (Feature) -> List<FaceLink>,
): Boolean? {
    if (listOf(this.part, part).any { it.featureOrNull(feature)?.definition is SketchFeature }) return null
    val now = part.featureOrNull(feature)?.takeIf { !it.suppressed && it.takesAPlace }
    val at = activePlaces[feature] ?: -1
    if (at < 0 || now == null) return at < 0 && now == null
    val before = active[at]
    return (before === now || before.standing() == now.standing()) && also[at].let { (needs, shapes) ->
        needs == alsoNeeds(now) && shapes == readsShape(now)
    }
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
            is ProfileDefinition.Polygon -> ProfileDefinition.Polygon("", profile.sides, "", profile.walls.map { "" })
            else -> profile
        },
        distance = "",
        origin = emptyList(),
    )
    is BlendFeature -> copy(size = "", second = "", forks = forks.map { it.copy(size = "", second = "") })
    is FaceMoveFeature -> copy(distance = "", rotations = rotations.map { it.copy(angle = "") })
    is ShellFeature -> copy(thickness = "")
    is DraftFeature -> copy(angle = "", plane = (plane as? PlaneReference.Principal)?.copy(origin = emptyList()) ?: plane)
    // Where a plane, line or point placed by its numbers stands decides no order: what reads it is put after it alike.
    is ConstructionFeature -> when (val placed = datum) {
        is Datum.Plane -> copy(datum = placed.copy(origin = emptyList()))
        is Datum.Line -> copy(datum = placed.copy(origin = emptyList()))
        is Datum.Point -> copy(datum = placed.copy(origin = emptyList()))
        // Nor how far off its face a plane on a face stands: the face it reads does.
        is Datum.OnFace -> copy(datum = placed.copy(origin = emptyList()))
        else -> this
    }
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
    var stepsTaken = 0
}

/** Whether [now] holds the elements [was] does, each alike but for where it stands, which no order reads. */
private fun alikeButPlaced(was: List<Element>, now: List<Element>): Boolean = was === now ||
    (was.size == now.size && was.indices.all { at -> was[at] == now[at] || was[at].placedAs(now[at]) == now[at] })

private fun Element.placedAs(other: Element): Element = located(other.location, other.rotation, other.origin)
