package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.DraftFeature
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope

/** How a feature changes the model, which decides its place where dependencies leave a choice. */
private enum class Effect { CREATES, ADDS, INTERSECTS, REMOVES, DRAFTS, BLENDS, SHELLS, COPIES, SPLITS }

// Where neither dependencies nor the order they were made in says (featureNeeds): a draft tilts walls before blends
// round their edges, and a shell hollows what blends and the rest made; a copy of a whole body comes after even that.
// A sketch makes nothing and is solved before any feature applies; it never takes a place among them. A press-pull
// moves a face where the features it depends on left it, with what adds material, before cuts take any away. A blend
// rounds the edges the rest left, after all of those. A pattern or a mirror of a whole body copies it as every other
// feature leaves it. A cutting plane splits what all of those left, last, so what its pieces derive from is whole
// before it forks, a hollow box splitting into two open halves; an edit of one of its pieces comes after it, since it
// acts on that piece.
private val Feature.effect: Effect
    get() = if (definition.repeatedBody != null) {
        Effect.COPIES
    } else {
        when (val operation = definition.operation) {
            null -> when (definition) {
                is FaceMoveFeature, is FaceConstraintFeature, is FaceDeleteFeature -> Effect.ADDS
                is BlendFeature -> Effect.BLENDS
                is ConstructionFeature -> if (cutting == null) Effect.CREATES else Effect.SPLITS
                is DraftFeature -> Effect.DRAFTS
                is ShellFeature -> Effect.SHELLS
                else -> Effect.CREATES
            }
            else -> operation.effect
        }
    }

/** Where what acts with a volume so goes, a feature or a composite element: made, added to, intersected, then cut. */
private val Operation.effect: Effect
    get() = when (this) {
        Operation.NewBody -> Effect.CREATES
        is Operation.Add -> Effect.ADDS
        is Operation.Intersect -> Effect.INTERSECTS
        is Operation.Cut -> Effect.REMOVES
    }

/** The bodies a cut, add or intersection chooses among; null for features that only make bodies. */
internal val Feature.scope: TargetScope? get() = definition.targets

/** What makes the feature a cutting plane; null for any other feature. */
internal val Feature.cutting: Cutting? get() = (definition as? ConstructionFeature)?.cutting

/**
 * Whether the feature takes a place in the order: a sketch is solved before any feature applies. Construction geometry
 * takes one as everything else does, where links may hold it once what they reach is made (Model: links).
 */
internal val Feature.takesAPlace: Boolean
    get() = definition !is SketchFeature

/** The face a construction plane lies on or a construction line lies along the axis of, where it is linked to one. */
internal val Feature.planeOn: FaceLink? get() = (definition as? ConstructionFeature)?.datum?.lyingOn

/** The face a feature reads as the features made before it leave it: a linked extrusion's, a plane on a face's. */
internal val Feature.faceRead: FaceLink? get() = extrudedFace ?: planeOn

/** The face an extrusion's profile is linked to, if it is. */
internal val Feature.extrudedFace: FaceLink? get() = ((definition as? ExtrudeFeature)?.profile as? ProfileDefinition.Face)?.link

/**
 * Features this one reads: the creators of the bodies it lists, those that made and split a face it moves, those that
 * made and split the faces of the edges it blends, and for an extrusion linked to a face, those that made and split
 * that face and the creator of its body.
 */
internal fun Feature.dependencies(): Set<FeatureId> = dependsOn

/**
 * Whether [feature] of this part, needing [other] before it, builds on it in fact, as [evaluation] made them: it reads
 * [other] by name, or [other] made or changed a volume [feature] made or changed. An order may hold a blend after every
 * cut made before it that might reach its volume; one that reached another volume is no dependency of it.
 */
fun Part.buildsOn(feature: FeatureId, other: FeatureId, evaluation: Evaluation): Boolean {
    if (other in (featureOrNull(feature)?.dependencies() ?: return true)) return true
    val touched = { id: FeatureId ->
        (evaluation.outcomes[id] as? FeatureOutcome.Done)?.let { it.created + it.modified + it.removed }.orEmpty()
    }
    return touched(other).any(touched(feature)::contains)
}

/**
 * What this feature reads of others, each way it reads them with the features it reads that way ([dependencies]): worked
 * out once a feature, as an edit leaves every feature it does not change the very same object.
 */
internal fun Feature.builds(): List<Pair<Builds, Collection<FeatureId>>> = built

/** What [builds] says, worked out anew. */
internal fun Feature.buildsWorkedOut(): List<Pair<Builds, Collection<FeatureId>>> = listOfNotNull(
    scope?.include?.takeIf { it.isNotEmpty() }?.let { listed -> Builds.ACTS_ON to listed.map { it.creator } },
    faceRead?.let { (if (planeOn != null) Builds.LIES_ON else Builds.EXTRUDES) to featuresIn(FaceReference(it.made)) + it.body.creator },
    definition.faceLinksRead.takeIf { it.isNotEmpty() }?.let { links ->
        Builds.READS_FACE to links.flatMap { featuresIn(FaceReference(it.made)) + it.body.creator }
    },
    definition.pathRead?.facesRead?.takeIf { it.isNotEmpty() }?.let { Builds.READS_FACE to it.flatMap(::featuresIn) },
    definition.repeated?.let { Builds.COPIES to listOf(it) },
    ((definition as? ExtrudeFeature)?.extent as? Extent.UpTo)?.let { Builds.RUNS_UP_TO to listOf(it.plane) },
    planeBuilds(),
    // The plane its volumes are reflected in where they stand: a face's or a construction plane's, made first.
    mirroredIn?.let { plane ->
        Builds.MIRRORS_IN to when (plane) {
            is PlaneReference.Construction -> listOf(plane.feature)
            is PlaneReference.Face -> featuresIn(FaceReference(plane.link.made))
            is PlaneReference.Principal, is PlaneReference.Fixed -> emptyList()
        }
    }?.takeIf { it.second.isNotEmpty() },
) + faceEditBuilds()

// How an edit of a volume's own faces reads the features that made and split them, or the volumes it edits.
private fun Feature.faceEditBuilds(): List<Pair<Builds, Collection<FeatureId>>> = when (val definition = definition) {
    // An edit of one piece of a split comes after the plane that made it.
    is FaceMoveFeature -> listOf(
        Builds.MOVES to definition.faces.flatMap(::featuresIn).toSet() + listOfNotNull(definition.body?.creator),
        Builds.TURNS_ABOUT to definition.rotations.flatMap { it.about.faces.flatMap(::featuresIn) } +
            definition.rotations.mapNotNull { (it.about as? RotationAxis.Construction)?.feature },
    )
    // Faces are deleted where what made and split them left them: a pocket's walls go after the cut that made the pocket.
    is FaceDeleteFeature -> {
        val makers = definition.faces.flatMap(::featuresIn).toSet() + listOfNotNull(definition.body?.creator)
        listOf(Builds.DELETES to makers)
    }
    // A chain needs only the face it keeps to: it is found again from whichever of its edges are there, so a round
    // whose edges it took in when picked may go after it again (report 642).
    is BlendFeature -> listOf(
        (if (definition.shape == BlendShape.CHAMFER) Builds.CHAMFERS else Builds.FILLETS) to
            definition.edges.flatMap { featuresIn(it.first) + featuresIn(it.second) } + definition.faces.flatMap(::featuresIn) +
            definition.chains.flatMap { featuresIn(it.along) } + definition.bodies.map { it.creator },
    )
    is ShellFeature -> listOf(Builds.HOLLOWS to definition.open.flatMap(::featuresIn) + definition.bodies.map { it.creator })
    is DraftFeature -> listOf(Builds.TILTS to definition.faces.flatMap(::featuresIn))
    is FaceConstraintFeature ->
        listOf(Builds.MOVES to featuresIn(definition.held) + featuresIn(definition.moved) + listOfNotNull(definition.body?.creator))
    is RevolveFeature -> listOfNotNull(
        (definition.axis as? RevolveAxis.About)?.about?.let { about ->
            Builds.TURNS_ABOUT to about.faces.flatMap(::featuresIn) + listOfNotNull((about as? RotationAxis.Construction)?.feature)
        },
    )
    is PatternFeature -> listOfNotNull(
        // The line it repeats round, or along: a face's or a construction line's, made first.
        ((definition.placement as? Placement.Around)?.about ?: (definition.placement as? Placement.Along)?.along)?.let { about ->
            Builds.TURNS_ABOUT to about.faces.flatMap(::featuresIn) + listOfNotNull((about as? RotationAxis.Construction)?.feature)
        },
    )
    else -> emptyList()
}

// What a plane is made from comes first: a face's makers, or a construction plane where it takes a place.
private fun Feature.planeBuilds(): Pair<Builds, Collection<FeatureId>>? = when (val plane = planeRead) {
    is PlaneReference.Face -> featuresIn(FaceReference(plane.link.made)) + plane.link.body.creator
    is PlaneReference.Construction -> setOf(plane.feature)
    is PlaneReference.Principal, is PlaneReference.Fixed, null -> null
}?.let {
    when (definition) {
        is MirrorFeature -> Builds.MIRRORS_IN
        is DraftFeature -> Builds.DRAFTS_ABOUT
        else -> Builds.CUTS_ALONG
    } to it
}

/** The plane a mirror reflects in, a cut by a plane cuts with or a draft drafts about; null for any other feature. */
internal val Feature.planeRead: PlaneReference? get() = definition.planeHeld

/** The plane this definition holds, as [Feature.planeRead] says. */
internal val FeatureDefinition.planeHeld: PlaneReference?
    get() = when (this) {
        is MirrorFeature -> plane
        is PlaneCutFeature -> plane
        is DraftFeature -> plane
        else -> null
    }

/** This definition, a mirror, a cut by a plane or a draft, holding [plane] in place of its own; any other as it is. */
internal fun FeatureDefinition.reading(plane: PlaneReference): FeatureDefinition = when (this) {
    is MirrorFeature -> copy(plane = plane)
    is PlaneCutFeature -> copy(plane = plane)
    is DraftFeature -> copy(plane = plane)
    else -> this
}

/** A step of one scope's evaluation: one of its own features applied, or one of its elements taken in, as made on its own. */
sealed interface OrderStep {
    data class Apply(val feature: FeatureId) : OrderStep

    data class Include(val element: ElementId) : OrderStep
}

/**
 * One scope's order: its [steps] as they go, the features of it [cyclic] in a dependency cycle, and what each step
 * [needs] before it, as dependencies and the faces it reads decide whatever the priorities.
 */
class ScopeOrder internal constructor(
    val steps: List<OrderStep>,
    val cyclic: List<FeatureId>,
    val needs: Map<OrderStep, Set<OrderStep>>,
    /** Those of [needs] written out to put the steps in order: the rest are written out only when asked for. */
    internal val writtenOut: Map<OrderStep, Set<OrderStep>> = needs,
    /** What goes after every step where nothing it needs says otherwise; null where a step is in a loop. */
    private val highest: Precedence? = null,
    /** The order this is with one step more, last ([withLast]). */
    private val before: ScopeOrder? = null,
) {
    /** How many of [needs] were written out. */
    internal val waitsKept: Int get() = writtenOut.values.sumOf { it.size }

    /**
     * This order with [feature] of the same scope, made after every other, as its last step, [needed] telling what it
     * needs; null where it may go before another, or changes what another waits for. No other step is gone through.
     */
    internal fun withLast(feature: Feature, needed: () -> Set<OrderStep>): ScopeOrder? {
        val own = Precedence(feature.priority, feature.effect.ordinal, feature = feature.id)
        val waitedFor = feature.leavesVolumesUnknown || feature.definition.facesMoved.isNotEmpty()
        if (highest == null || own <= highest || waitedFor) return null
        val step = OrderStep.Apply(feature.id)
        val asked by lazy(needed)
        val written = NeedsWithLast(writtenOut, step) { asked }
        return ScopeOrder(EditedList.of(steps).appending(step), cyclic, NeedsWithLast(needs, step) { asked }, written, own, this)
    }

    /** How many steps this has after those of [earlier], the order it was made of by [withLast]; null where it was not. */
    internal fun stepsAfter(earlier: ScopeOrder): Int? =
        generateSequence(this) { it.before }.indexOfFirst { it === earlier }.takeIf { it >= 0 }

    /**
     * The shortest loop [step] is in: the steps from what it needs back round to itself, each needing the next and the
     * last needing [step]; null where no needs lead back to it.
     */
    fun loopOf(step: OrderStep): List<OrderStep>? = pathFrom(step) { it == step }

    /**
     * The nearest step in a loop that [step], in none itself, waits for through what it needs; null where it waits for
     * none.
     */
    fun waitsFor(step: OrderStep): OrderStep? = pathFrom(step) { loopOf(it) != null }?.last()

    /** The shortest way from what [start] needs, through needs, to a step [found] accepts, that step last. */
    private fun pathFrom(start: OrderStep, found: (OrderStep) -> Boolean): List<OrderStep>? {
        val from = LinkedHashMap<OrderStep, OrderStep>()
        val pending = ArrayDeque(listOf(start))
        while (pending.isNotEmpty()) {
            val at = pending.removeFirst()
            needs[at].orEmpty().forEach { next ->
                if (found(next)) return generateSequence(at) { from[it] }.takeWhile { it != start }.toList().asReversed() + next
                if (next != start && next !in from) {
                    from[next] = at
                    pending += next
                }
            }
        }
        return null
    }
}

/** The faces a feature reads by link: the face it extrudes, the face it runs up to, the face it reflects in. */
val Feature.faceLinks: List<FaceLink>
    get() = listOfNotNull(
        planeOn,
        extrudedFace,
        ((definition as? ExtrudeFeature)?.extent as? Extent.UpToFace)?.link,
        (planeRead as? PlaneReference.Face)?.link,
    ) + definition.faceLinksRead

/**
 * The order scope [element] of this part goes in, or would with its priorities as they stand, the faces and planes its
 * features' sketches lie on as [evaluation] found them.
 */
fun Part.orderOf(element: ElementId?, evaluation: Evaluation): ScopeOrder =
    scopeOrder(this, element, alsoNeeds = { evaluation.faceMakers[it.id].orEmpty() })

/**
 * The order the steps of scope [element] of [part] go in, and its features caught in a dependency cycle. Dependencies
 * come first; where they leave a choice, lower priority first, an element's as a feature's; at the same priority its
 * elements are taken in first, then its features, and bodies are made before they are added to, added to before they are intersected and intersected before they are cut,
 * so one cut removes material from everything it overlaps and one intersection keeps what everything shares with it,
 * whatever a cut takes away later; the feature id settles only ties between features whose effects commute.
 *
 * An element waits for what the features within it read outside it, as a face one is linked to. A feature that extrudes
 * a linked face reads it as the features made before it leave it: it comes after each of them that could change the
 * face's body, by adding to, cutting, intersecting, moving or blending it, unless that one builds on it.
 */
internal fun scopeOrder(
    part: Part,
    element: ElementId?,
    alsoNeeds: (Feature) -> List<FeatureId>,
    readsShape: (Feature) -> List<FaceLink> = { emptyList() },
): ScopeOrder {
    // Of construction geometry a plane on a face takes a place, where the features before it leave the face, and a
    // cutting plane, which splits the volumes there when it does.
    val active = part.features.filter { !it.suppressed && it.takesAPlace }
    val byId = active.associateBy { it.id }
    val featureNeeds = featureNeeds(part, active, Reading(alsoNeeds, readsShape), element)
    val needs = featureNeeds.explicit
    val children = part.elements.filter { it.parent == element }.map { it.id }.sorted()
    val childOf = children.flatMap { child -> part.within(child).map { it to child } }.toMap()
    val nodeOf = { id: FeatureId ->
        byId[id]?.let { feature ->
            if (feature.element ==
                element
            ) {
                OrderStep.Apply(id)
            } else {
                feature.element?.let(childOf::get)?.let(OrderStep::Include)
            }
        }
    }
    val own = active.filter { it.element == element }
    val stepNeeds: Map<OrderStep, Set<OrderStep>> = own.associate { feature ->
        OrderStep.Apply(feature.id) to needs.getValue(feature.id).mapNotNull(nodeOf).toSet() - OrderStep.Apply(feature.id)
    } + children.associate { child ->
        val node = OrderStep.Include(child)
        val within = active.filter { feature -> feature.element?.let(childOf::get) == child }
        // An instance waits for its source, and all the source holds, to be made.
        val sources = part.within(child).mapNotNull { part.elementsById[it]?.link?.source }.filter { it in part.elementsById }
        val linked = sources.flatMap { source ->
            listOfNotNull(childOf[source]?.let(OrderStep::Include)) +
                part.within(source).let { inside -> active.filter { it.element in inside } }.mapNotNull { nodeOf(it.id) }
        }
        node to (within.flatMap { needs.getValue(it.id) }.mapNotNull(nodeOf) + linked).toSet() - node
    }
    // Each step's place where nothing else decides, worked out once a step.
    val keys = stepNeeds.keys.associateWith { step -> precedenceOf(step, part, byId) }
    val precedence = compareBy<OrderStep> { keys.getValue(it) }
    val gates = StepGates(featureNeeds, nodeOf)
    val order = kahn(stepNeeds, precedence, gates)
    val placed = order.toSet()
    // An element caught in a cycle is still taken in, last, so its bodies are there; the cycle is told on the features.
    val stranded = children.map(OrderStep::Include).filterNot { it in placed }
    return ScopeOrder(
        order + stranded,
        own.map { it.id }.filterNot { OrderStep.Apply(it) in placed }.sorted(),
        gates.needs(stepNeeds),
        stepNeeds,
        keys.values.maxOrNull().takeIf { order.size == stepNeeds.size },
    )
}

/**
 * Where [step] goes among those dependencies leave free: its priority, then an element that makes volumes of its own
 * before features, and one that acts with its volume where a feature acting so would, by its effect; then the id.
 */
private fun precedenceOf(step: OrderStep, part: Part, byId: Map<FeatureId, Feature>): Precedence = when (step) {
    is OrderStep.Include -> part.element(step.element).let { element ->
        val effect = if (element.operation == Operation.NewBody) -1 else element.operation.effect.ordinal
        Precedence(element.priority, effect, element = step.element)
    }
    is OrderStep.Apply -> byId.getValue(step.feature).let { Precedence(it.priority, it.effect.ordinal, feature = it.id) }
}

/** Where a step goes among those dependencies leave free: by [priority], then [effect], elements first, then by id. */
internal data class Precedence(val priority: Int, val effect: Int, val element: ElementId? = null, val feature: FeatureId? = null) :
    Comparable<Precedence> {
    override fun compareTo(other: Precedence): Int =
        compareValuesBy(this, other, { it.priority }, { it.effect }, { it.element }, { it.feature })
}

/**
 * The gates of [needs] among the steps of one scope, [nodeOf] giving the step each feature is applied or taken in by: a
 * gated step goes only once every step that holds a feature of the pool its gate takes is placed. The pool's features
 * are grouped by scope, priority and the volume they are held to, each group in the order they were made, so a step is held against the first of
 * each group not yet placed, and looked at again only when that one is.
 */
private class StepGates(needs: FeatureNeeds, nodeOf: (FeatureId) -> OrderStep?) {
    private class Group(val scope: ElementId?, val priority: Int, val volume: FeatureId?, val members: List<Pair<Int, OrderStep>>) {
        var at = 0

        // The steps held on this group, the earliest made first: those its first member not placed was made before.
        val waiting = Heap<Pair<Int, OrderStep>>(compareBy { it.first })

        /** Moves past the members [placed]; the place the first member left was made in, or none past the last. */
        fun firstLeft(placed: Set<OrderStep>): Int {
            while (at < members.size && members[at].second in placed) at++
            return members.getOrNull(at)?.first ?: Int.MAX_VALUE
        }
    }

    private val groups: List<Group> = needs.pool.mapNotNull { one -> nodeOf(one.feature.id)?.let { one to it } }
        .groupBy { (one, _) -> Triple(one.feature.element, one.feature.priority, one.volume) }
        .map { (key, members) ->
            Group(key.first, key.second, key.third, members.map { (one, step) -> one.made to step }.sortedBy { it.first })
        }

    private val ofNode: Map<OrderStep, List<Group>> =
        groups.flatMap { group ->
            group.members.map { it.second to group }
        }.groupBy({ it.first }, { it.second }).mapValues { it.value.distinct() }

    private val held: Map<OrderStep, Pair<Int, List<Group>>> = needs.gates.entries.associate { (id, gate) ->
        val earlier = gate.earlier
        val against = groups.filter { group ->
            group.scope in earlier.reaching && (earlier.priority == null || group.priority <= earlier.priority) &&
                (group.volume == null || group.volume in gate.volumes)
        }
        OrderStep.Apply(id) to (earlier.made to against)
    }

    private val placed = LinkedHashSet<OrderStep>()

    /** Whether [step] may go now; where not, it is held until the step it waits for is placed. */
    fun open(step: OrderStep): Boolean {
        val (made, against) = held[step] ?: return true
        val blocking = against.firstOrNull { group -> group.firstLeft(placed) < made } ?: return true
        blocking.waiting.push(made to step)
        return false
    }

    /** Notes [step] placed; returns the steps held on it that may be looked at again. */
    fun placing(step: OrderStep): List<OrderStep> {
        placed += step
        return ofNode[step].orEmpty().flatMap { group ->
            val first = group.firstLeft(placed)
            generateSequence { group.waiting.takeIf { it.isNotEmpty() && it.peek().first <= first }?.pop()?.second }.toList()
        }
    }

    /** [explicit] with what each gated step waits for written out, each when it is first asked for. */
    fun needs(explicit: Map<OrderStep, Set<OrderStep>>): Map<OrderStep, Set<OrderStep>> = if (held.isEmpty()) {
        explicit
    } else {
        GatedNeeds(explicit) { step ->
            held[step]?.let { (made, against) ->
                against.flatMap { group -> group.members.takeWhile { it.first < made }.map { it.second } }.toSet() - step
            }.orEmpty()
        }
    }
}

/** [others] with those of [last], [needed], written out only when asked for. */
private class NeedsWithLast(
    private val others: Map<OrderStep, Set<OrderStep>>,
    private val last: OrderStep,
    needed: () -> Set<OrderStep>,
) : AbstractMap<OrderStep, Set<OrderStep>>() {
    private val own by lazy(needed)

    override fun get(key: OrderStep): Set<OrderStep>? = if (key == last) own else others[key]

    override fun containsKey(key: OrderStep): Boolean = key == last || key in others

    override val entries: Set<Map.Entry<OrderStep, Set<OrderStep>>> by lazy { (LinkedHashMap(others) + (last to own)).entries }
}

/** Needs of which some are written out only when asked for, [gated], each once. */
private class GatedNeeds(private val explicit: Map<OrderStep, Set<OrderStep>>, private val gated: (OrderStep) -> Set<OrderStep>) :
    AbstractMap<OrderStep, Set<OrderStep>>() {
    private val written = LinkedHashMap<OrderStep, Set<OrderStep>>()

    override fun get(key: OrderStep): Set<OrderStep>? = explicit[key]?.let { needs ->
        written.getOrPut(key) { gated(key).takeIf { it.isNotEmpty() }?.let { needs + it } ?: needs }
    }

    override fun containsKey(key: OrderStep): Boolean = key in explicit

    private data class Entry(override val key: OrderStep, override val value: Set<OrderStep>) : Map.Entry<OrderStep, Set<OrderStep>>

    override val entries: Set<Map.Entry<OrderStep, Set<OrderStep>>> by lazy {
        explicit.keys.mapTo(LinkedHashSet()) { key -> Entry(key, getValue(key)) }
    }
}

/**
 * What placed the faces each feature reads, which it comes after whatever their priorities (owner reports 314, 315): an
 * edge lies where its two faces do, and a face where its moves leave it. Every face move or draft of a face it blends
 * round or reads by link, or of any face of a volume it blends whole; a shell comes after the face moves of every
 * face of the volumes it hollows, a loft after those of every face of a volume a profile of it is a face of, a draft
 * after those of its faces, and a face move reads none. So a chamfer of an
 * extended face's edge comes after the extension, and a shell's walls keep their thickness round a face pulled out,
 * however either was added or listed, and the same elements give the same shape. A shell and a draft of the same
 * volume go by which was made first, as a shell and a blend do ([featureNeeds], regression case 374): walls of one
 * thickness tilted with the draft before the shell, or the outside alone tilted after it.
 */
private fun placers(active: List<Feature>): (Feature) -> List<FeatureId> {
    val placing = active.flatMap { feature -> feature.definition.facesMoved.map { feature to it } }
    if (placing.isEmpty()) return { emptyList() }
    fun of(faces: List<Pair<Feature, FaceReference>>, face: String) =
        faces.filter { baseOf(FaceName(it.second.value)) == baseOf(FaceName(face)) }.map { it.first.id }
    val moves = placing.filter { it.first.definition is FaceMoveFeature }
    fun ofFace(face: String) = of(placing, face)
    fun ofBody(faces: List<Pair<Feature, FaceReference>>, body: BodyId) = faces.filter { (feature, face) ->
        body.creator in featuresIn(face) || (feature.definition as? FaceMoveFeature)?.body == body
    }.map { it.first.id }
    return { feature ->
        when (val definition = feature.definition) {
            is FaceMoveFeature, is FaceConstraintFeature, is FaceDeleteFeature -> emptyList()
            is DraftFeature -> definition.faces.flatMap { of(moves, it.value) }
            is BlendFeature ->
                definition.edgesNamed.flatMap { ofFace(it.first.value) + ofFace(it.second.value) } +
                    definition.chains.flatMap { ofFace(it.along.value) } +
                    definition.faces.flatMap { ofFace(it.value) } + definition.bodies.flatMap { ofBody(placing, it) }
            // Its walls lie within every outside face of the volumes it hollows, those it opens through or names.
            is ShellFeature ->
                (definition.bodies + definition.open.flatMap(::featuresIn).map { BodyId.of(it) }).distinct().flatMap { ofBody(moves, it) }
            // A face's outline is where the faces round it end: one of them moved reshapes the profile the loft runs through.
            is LoftFeature -> definition.faceLinksRead.flatMap { ofBody(moves, it.body) }
            else -> emptyList()
        } + feature.faceLinks.flatMap { ofFace(it.made) }
    }
}

/**
 * What each of [active] needs before it: its dependencies, and for a feature that reads faces or bodies as the features
 * made before it leave them (one extruding a linked face, a blend, a shell, a draft), the features made before it that
 * could change those bodies, those of their scopes and the scopes around them, that add, cut, intersect, move, draft,
 * blend or hollow, less any that build on it. So a blend, shell or draft picked on the model as it stands applies to
 * what was picked on (owner reports 367, 374); only a lower priority, the user's own say, puts it before one of them.
 */
private fun featureNeeds(part: Part, active: List<Feature>, reading: Reading, level: ElementId?): FeatureNeeds {
    val (alsoNeeds, readsShape) = reading
    val ids = active.map { it.id }.toSet()
    val placing = placers(active)
    val base = active.associate { feature ->
        feature.id to (feature.dependencies() + alsoNeeds(feature) + placing(feature)).filter { it in ids && it != feature.id }
            .toSet()
    }
    val linked = active.filter { readsShapes(it, readsShape) }
    if (linked.isEmpty()) return FeatureNeeds(base, emptyMap(), emptyList())
    val neededBy = base.entries.flatMap { (id, needed) -> needed.map { it to id } }.groupBy({ it.first }, { it.second })
    val made = active.withIndex().associate { (index, feature) -> feature.id to index }
    val byId = active.associateBy { it.id }
    val takenInFirst = takenInFirst(part, active, neededBy)
    val volumes = Volumes.of(active)
    // What could change a body a feature reads: all that is not held to volumes of its own, and what is held to its.
    val changing = active.filter { it.effect != Effect.CREATES }
    val (held, free) = changing.partition { volumes.of(it) != null }
    val heldTo = held.flatMap { other -> volumes.of(other).orEmpty().map { it to other } }.groupBy({ it.first }, { it.second })
    // Where which volume a face lies on is not known, every edit may reach every volume, as every cut may.
    val pool = if (volumes.known) free else changing
    val pooled = pool.mapTo(LinkedHashSet()) { it.id }
    val heldIn = { reached: Set<FeatureId> -> reached.flatMap { heldTo[it].orEmpty() } }
    val reads = linked.associate { feature ->
        val creators = creatorsRead(feature, readsShape)
        val bodyScopes = creators.mapNotNull { byId[it]?.element }
        val reaching = (bodyScopes + bodyScopes.flatMap(part::ancestors)).toSet<ElementId?>() + null
        // Priority stays the user's say: a blend moved before the shell by priority is not held after it.
        val earlier = Earlier(made.getValue(feature.id), feature.priority.takeIf { feature.faceRead == null }, reaching)
        feature.id to Reads(creators, earlier, reachable(listOf(feature.id)) { neededBy[it].orEmpty() })
    }

    // Whether [reader], one that reads volumes as those made before it leave them, waits for [other] for that.
    fun waits(reader: Feature, other: Feature): Boolean =
        reads[reader.id]?.waits(reader, other, made.getValue(other.id), takenInFirst) == true
    // What each feature needs before it, however far back, of what it names and reads by name.
    val needs = LinkedHashMap<FeatureId, Set<FeatureId>>()
    fun needing(id: FeatureId): Set<FeatureId> = needs.getOrPut(id) { reachable(listOf(id)) { base[it].orEmpty().toList() } }
    val gates = LinkedHashMap<FeatureId, Gate>()
    val explicit = base + linked.mapNotNull { feature ->
        val (creators, earlier, buildsOnIt) = reads.getValue(feature.id)
        val reached = if (volumes.known) volumes.among(creators) else emptySet()
        // What builds on it and it would otherwise wait for: it may not wait for one that waits for any of those
        // itself, as a fillet made before it waits for one round a face it moves (report 81).
        val building = buildsOnIt.filter { id -> id != feature.id && earlier.takes(byId.getValue(id), made.getValue(id)) }
        val qualifies = { other: Feature ->
            waits(feature, other) && building.none { id -> id in needing(other.id) || waits(other, byId.getValue(id)) }
        }
        // At the level being ordered, what it waits for of the many that may reach its volumes is kept as a gate, unless
        // one of them builds on it, which it then must not wait for.
        if (feature.element == level && building.none { it in pooled || volumes.of(byId.getValue(it)).orEmpty().any(reached::contains) }) {
            gates[feature.id] = Gate(earlier, reached)
            feature.id to base.getValue(feature.id)
        } else {
            feature.id to base.getValue(feature.id) + (pool + heldIn(reached)).filter(qualifies).map { it.id }
        }
    }
    val pooledIn = { volume: FeatureId?, all: List<Feature> -> all.map { Pooled(it, made.getValue(it.id), volume) } }
    val byVolume = if (volumes.known) heldTo.flatMap { (volume, all) -> pooledIn(volume, all) } else emptyList()
    return FeatureNeeds(explicit, gates, pooledIn(null, pool) + byVolume)
}

/** Whether [feature] reads any face or volume as the features made before it leave them. */
private fun readsShapes(feature: Feature, readsShape: (Feature) -> List<FaceLink>): Boolean =
    creatorsRead(feature, readsShape).isNotEmpty() || feature.definition.facesRead.isNotEmpty()

/** The features that made what [feature] reads as the features made before it leave them, faces and volumes alike. */
private fun creatorsRead(feature: Feature, readsShape: (Feature) -> List<FaceLink>): List<FeatureId> =
    listOfNotNull(feature.faceRead?.body?.creator) + feature.definition.facesRead.flatMap(::featuresIn) +
        feature.definition.bodiesRead.map { it.creator } +
        readsShape(feature).flatMap { featuresIn(FaceReference(it.made)) + it.body.creator }

/** What a feature reads as the features made before it leave them: the [creators] of what it reads, the [earlier] ones it may wait for, and what [buildsOnIt]. */
private data class Reads(val creators: List<FeatureId>, val earlier: Earlier, val buildsOnIt: Set<FeatureId>) {
    /** Whether [reader], reading so, waits for [other], made at [otherMade], unless [takenInFirst] says it cannot follow it. */
    fun waits(reader: Feature, other: Feature, otherMade: Int, takenInFirst: (Feature, Feature) -> Boolean): Boolean =
        earlier.takes(other, otherMade) && other.id !in buildsOnIt && !takenInFirst(reader, other)
}

/**
 * Whether a feature, within an element, cannot follow another outside it: an element is made on its own and then taken
 * in, so one within it cannot follow one outside that builds on what the element holds, as a shell at the part's level
 * of a body the element makes. The element comes first.
 */
private fun takenInFirst(part: Part, active: List<Feature>, neededBy: Map<FeatureId, List<FeatureId>>): (Feature, Feature) -> Boolean {
    val buildingOn = LinkedHashMap<ElementId, Set<FeatureId>>()
    return { feature, other ->
        val around = feature.element?.let { listOf(it) + part.ancestors(it) }.orEmpty()
        val at = around.indexOf(other.element)
        // The element of the other's level that holds the feature: taken in there as one step.
        val step = if (other.element == null) around.lastOrNull() else around.getOrNull(at - 1)
        step != null && other.id in buildingOn.getOrPut(step) {
            val inside = part.within(step)
            reachable(active.filter { it.element in inside }.map { it.id }) { neededBy[it].orEmpty() }
        }
    }
}

/**
 * What each feature needs before it, [explicit]ly, and for those [gates] name, also every one of [pool] that the gate
 * takes: kept apart, since every edit of a volume's faces may wait for every cut made before it and every such edit of
 * that volume, which written out grows with the square of the part.
 */
private class FeatureNeeds(val explicit: Map<FeatureId, Set<FeatureId>>, val gates: Map<FeatureId, Gate>, val pool: List<Pooled>)

/** A [feature], [made] at its place, that may change any volume or, where one is given, only the [volume] it is held to. */
private class Pooled(val feature: Feature, val made: Int, val volume: FeatureId?)

/** What a feature waits for of a pool: what is [earlier], and may change any volume or one of its [volumes]. */
private class Gate(val earlier: Earlier, val volumes: Set<FeatureId>)

/**
 * What a feature that reads volumes as the features made before it leave them waits for of those that may change any:
 * those made before it, [made] being its place, in a scope it [reaching]s, at its [priority] or lower where that counts.
 */
private class Earlier(val made: Int, val priority: Int?, val reaching: Set<ElementId?>) {
    fun takes(other: Feature, otherMade: Int): Boolean =
        otherMade < made && other.element in reaching && (priority == null || other.priority <= priority)
}

// Whether it adds to whatever it meets, splits volumes or copies them, so which volume a face lies on is not known before.
private val Feature.leavesVolumesUnknown: Boolean
    get() = effect == Effect.SPLITS || effect == Effect.COPIES || (definition.operation is Operation.Add && !addsToOneAtMost) ||
        (definition as? FaceMoveFeature)?.body != null

// Whether an add names the volume it joins, one at most, so which volumes are one is known before any is made.
private val Feature.addsToOneAtMost: Boolean get() = scope?.let { it.mode == TargetMode.LISTED && it.include.size <= 1 } == true

/**
 * Which volumes the features that edit faces in place are held to, where that is known before anything is made: a
 * chamfer, a shell, a draft or a move of a face changes only the volumes its faces lie on, so one of another volume
 * neither waits for it nor is waited for by it. A volume is known by the feature that made it, with every feature added
 * to it by name. Where anything adds to whatever it meets, splits volumes or copies them, a face's volume is not known
 * until it is made, and every such feature is taken to reach every volume.
 */
private class Volumes(val known: Boolean, private val whole: Map<FeatureId, FeatureId>) {
    /** The volumes the makers [creators] made, each by the one name its volume goes by; one for all where unknown. */
    fun among(creators: List<FeatureId>): Set<FeatureId> = if (known) creators.mapTo(LinkedHashSet()) { whole[it] ?: it } else EVERY

    /** The volumes [feature] is held to; null for one that may change any volume it meets. */
    fun of(feature: Feature): Set<FeatureId>? = when (val definition = feature.definition) {
        is BlendFeature, is ShellFeature, is DraftFeature, is FaceMoveFeature, is FaceConstraintFeature,
        is FaceDeleteFeature,
        -> among(
            (definition.facesRead + definition.facesMoved).flatMap(::featuresIn) + definition.bodiesRead.map { it.creator },
        )
        else -> null
    }

    companion object {
        private val EVERY = setOf(FeatureId(""))

        fun of(active: List<Feature>): Volumes {
            if (active.any { it.leavesVolumesUnknown }) return Volumes(false, emptyMap())
            // Each feature added to the one volume it lists goes by that volume's name, followed to its end.
            val joined = active.filter { it.definition.operation is Operation.Add }
                .mapNotNull { add -> add.scope?.include?.singleOrNull()?.let { add.id to it.creator } }.toMap()
            fun end(id: FeatureId, seen: Set<FeatureId>): FeatureId = joined[id]?.takeIf { it !in seen }?.let { end(it, seen + id) } ?: id
            return Volumes(true, joined.keys.associateWith { end(it, emptySet()) })
        }
    }
}

/** The features reachable from any of [start] by [next], [start] among them. */
private fun reachable(start: List<FeatureId>, next: (FeatureId) -> List<FeatureId>): Set<FeatureId> {
    val seen = start.toCollection(LinkedHashSet())
    val pending = ArrayDeque(start)
    while (pending.isNotEmpty()) next(pending.removeLast()).filter(seen::add).forEach(pending::addLast)
    return seen
}

/**
 * Kahn's order of [needs]' keys: of the steps whose needs are placed and whose [gates] are open, the first by
 * [precedence] goes next.
 */
private fun kahn(needs: Map<OrderStep, Set<OrderStep>>, precedence: Comparator<OrderStep>, gates: StepGates): List<OrderStep> {
    // Each step by its place in precedence, worked out once, so the steps ready are weighed as numbers.
    val steps = needs.keys.sortedWith(precedence)
    val rank = LinkedHashMap<OrderStep, Int>(steps.size * 2).also { ranks -> steps.forEachIndexed { at, step -> ranks[step] = at } }
    val waiting = IntArray(steps.size) { needs.getValue(steps[it]).size }
    val neededBy = Array(steps.size) { ArrayList<Int>(0) }
    needs.forEach { (step, needed) -> needed.forEach { other -> rank[other]?.let { neededBy[it] += rank.getValue(step) } } }
    val ready = Heap<Int>(naturalOrder())
    val release = { at: Int -> if (gates.open(steps[at])) ready.push(at) }
    steps.indices.filter { waiting[it] == 0 }.forEach(release)
    val order = ArrayList<OrderStep>(steps.size)
    while (ready.isNotEmpty()) {
        val next = steps[ready.pop()]
        order += next
        neededBy[rank.getValue(next)].forEach { at -> if (--waiting[at] == 0) release(at) }
        gates.placing(next).filter(gates::open).forEach { ready.push(rank.getValue(it)) }
    }
    return order
}

/** A binary heap: the least item by [comparator] taken first, each push and pop costing the logarithm of its size. */
internal class Heap<T>(private val comparator: Comparator<T>) {
    private val items = ArrayList<T>()

    fun isNotEmpty(): Boolean = items.isNotEmpty()

    fun peek(): T = items.first()

    fun push(item: T) {
        items += item
        var child = items.lastIndex
        while (child > 0) {
            val parent = (child - 1) / 2
            if (comparator.compare(items[child], items[parent]) >= 0) break
            swap(child, parent)
            child = parent
        }
    }

    fun pop(): T {
        val least = items.first()
        val last = items.removeAt(items.lastIndex)
        if (items.isNotEmpty()) {
            items[0] = last
            var parent = 0
            while (true) {
                val left = 2 * parent + 1
                val right = left + 1
                var smallest = parent
                if (left < items.size && comparator.compare(items[left], items[smallest]) < 0) smallest = left
                if (right < items.size && comparator.compare(items[right], items[smallest]) < 0) smallest = right
                if (smallest == parent) break
                swap(parent, smallest)
                parent = smallest
            }
        }
        return least
    }

    private fun swap(a: Int, b: Int) {
        val held = items[a]
        items[a] = items[b]
        items[b] = held
    }
}

/**
 * What a feature reads besides its own definition: the features [alsoNeeds] before it, and the faces whose whole shape
 * the links holding it read ([Anchor.shapesRead]), which it reads as the features made before it leave them.
 */
private data class Reading(val alsoNeeds: (Feature) -> List<FeatureId>, val readsShape: (Feature) -> List<FaceLink>)
