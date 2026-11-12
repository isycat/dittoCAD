package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.DraftFeature
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.TargetScope
import dittocad.model.document.TurnAxis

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
        when (definition.operation) {
            Operation.NewBody -> Effect.CREATES
            null -> when (definition) {
                is FaceMoveFeature, is FaceTurnFeature, is FaceConstraintFeature -> Effect.ADDS
                is BlendFeature -> Effect.BLENDS
                is ConstructionFeature -> if (cutting == null) Effect.CREATES else Effect.SPLITS
                is DraftFeature -> Effect.DRAFTS
                is ShellFeature -> Effect.SHELLS
                else -> Effect.CREATES
            }
            is Operation.Add -> Effect.ADDS
            is Operation.Intersect -> Effect.INTERSECTS
            is Operation.Cut -> Effect.REMOVES
        }
    }

/** The bodies a cut, add or intersection chooses among; null for features that only make bodies. */
internal val Feature.scope: TargetScope? get() = definition.targets

/** What makes the feature a cutting plane; null for any other feature. */
internal val Feature.cutting: Cutting? get() = (definition as? ConstructionFeature)?.cutting

/** The face a construction plane lies on, where it is one on a face. */
internal val Feature.planeOn: FaceLink? get() = ((definition as? ConstructionFeature)?.datum as? Datum.OnFace)?.link

/** The face a feature reads as the features made before it leave it: a linked extrusion's, a plane on a face's. */
internal val Feature.faceRead: FaceLink? get() = link ?: planeOn

/** The face an extrusion's profile is linked to, if it is. */
internal val Feature.link: FaceLink? get() = ((definition as? ExtrudeFeature)?.profile as? ProfileDefinition.Face)?.link

/**
 * Features this one reads: the creators of the bodies it lists, those that made and split a face it moves, those that
 * made and split the faces of the edges it blends, and for an extrusion linked to a face, those that made and split
 * that face and the creator of its body.
 */
internal fun Feature.dependencies(): Set<FeatureId> = scope?.include?.map {
    it.creator
}?.toSet().orEmpty() + (definition as? FaceMoveFeature)?.face?.let(::featuresIn).orEmpty() +
    (definition as? BlendFeature)?.let { blend ->
        blend.edges.flatMap { featuresIn(it.first) + featuresIn(it.second) } + blend.faces.flatMap(::featuresIn) +
            blend.bodies.map { it.creator }
    }.orEmpty() +
    faceRead?.let { featuresIn(FaceReference(it.made)) + it.body.creator }.orEmpty() +
    definition.faceLinksRead.flatMap { featuresIn(FaceReference(it.made)) + it.body.creator } +
    listOfNotNull(definition.repeated, ((definition as? ExtrudeFeature)?.extent as? Extent.UpTo)?.plane) +
    // An edit of one piece of a split comes after the plane that made it.
    listOfNotNull((definition as? FaceMoveFeature)?.body?.creator) +
    (definition as? ShellFeature)?.let { shell ->
        shell.open.flatMap(::featuresIn) + shell.bodies.map { it.creator }
    }.orEmpty() +
    (definition as? DraftFeature)?.faces?.flatMap(::featuresIn).orEmpty() +
    (definition as? FaceConstraintFeature)?.let { held ->
        featuresIn(held.held) + featuresIn(held.moved) + listOfNotNull(held.body?.creator)
    }.orEmpty() +
    (definition as? FaceTurnFeature)?.let { turn ->
        featuresIn(turn.face) + turn.about.faces.flatMap(::featuresIn) +
            listOfNotNull(turn.body?.creator, (turn.about as? TurnAxis.Construction)?.feature)
    }.orEmpty() +
    // What a plane is made from comes first: a face's makers, or a construction plane where it takes a place.
    when (val plane = planeRead) {
        is PlaneReference.Face -> featuresIn(FaceReference(plane.link.made)) + plane.link.body.creator
        is PlaneReference.Construction -> setOf(plane.feature)
        is PlaneReference.Principal, is PlaneReference.Fixed, null -> emptySet()
    } -
    id

/** The plane a mirror reflects in or a cut by a plane cuts with; null for any other feature. */
internal val Feature.planeRead: PlaneReference?
    get() = when (val definition = definition) {
        is MirrorFeature -> definition.plane
        is PlaneCutFeature -> definition.plane
        else -> null
    }

/** A step of one scope's evaluation: one of its own features applied, or one of its elements taken in, as made on its own. */
internal sealed interface Step {
    data class Apply(val feature: FeatureId) : Step

    data class Include(val element: ElementId) : Step
}

/** The faces a feature reads by link: the face it extrudes, the face it runs up to, the face it reflects in. */
internal val Feature.faceLinks: List<FaceLink>
    get() = listOfNotNull(
        planeOn,
        link,
        ((definition as? ExtrudeFeature)?.extent as? Extent.UpToFace)?.link,
        (planeRead as? PlaneReference.Face)?.link,
    ) + definition.faceLinksRead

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
internal fun scopeOrder(part: Part, element: ElementId?, alsoNeeds: (Feature) -> List<FeatureId>): Pair<List<Step>, List<FeatureId>> {
    // Of construction geometry a plane on a face takes a place, where the features before it leave the face, and a
    // cutting plane, which splits the volumes there when it does.
    val active = part.features.filterNot {
        it.suppressed || it.definition is SketchFeature ||
            (it.definition is ConstructionFeature && it.planeOn == null && it.cutting == null)
    }
    val byId = active.associateBy { it.id }
    val needs = featureNeeds(part, active, alsoNeeds)
    val children = part.elements.filter { it.parent == element }.map { it.id }.sorted()
    val childOf = children.flatMap { child -> part.within(child).map { it to child } }.toMap()
    val nodeOf = { id: FeatureId ->
        byId[id]?.let { feature ->
            if (feature.element ==
                element
            ) {
                Step.Apply(id)
            } else {
                feature.element?.let(childOf::get)?.let(Step::Include)
            }
        }
    }
    val own = active.filter { it.element == element }
    val stepNeeds: Map<Step, Set<Step>> = own.associate { feature ->
        Step.Apply(feature.id) to needs.getValue(feature.id).mapNotNull(nodeOf).toSet() - Step.Apply(feature.id)
    } + children.associate { child ->
        val node = Step.Include(child)
        val within = active.filter { feature -> feature.element?.let(childOf::get) == child }
        node to within.flatMap { needs.getValue(it.id) }.mapNotNull(nodeOf).toSet() - node
    }
    val features = compareBy<Feature>({ it.priority }, { it.effect }, { it.id })
    val elementPriority = part.elements.associate { it.id to it.priority }
    val priorityOf = { step: Step ->
        when (step) {
            is Step.Include -> elementPriority[step.element] ?: 0
            is Step.Apply -> byId.getValue(step.feature).priority
        }
    }
    val precedence = Comparator<Step> { a, b ->
        when {
            priorityOf(a) != priorityOf(b) -> priorityOf(a).compareTo(priorityOf(b))
            a is Step.Include && b is Step.Include -> a.element.compareTo(b.element)
            a is Step.Include -> -1
            b is Step.Include -> 1
            else -> features.compare(byId.getValue((a as Step.Apply).feature), byId.getValue((b as Step.Apply).feature))
        }
    }
    val order = kahn(stepNeeds, precedence)
    val placed = order.toSet()
    // An element caught in a cycle is still taken in, last, so its bodies are there; the cycle is told on the features.
    val stranded = children.map(Step::Include).filterNot { it in placed }
    return order + stranded to own.map { it.id }.filterNot { Step.Apply(it) in placed }.sorted()
}

/**
 * What placed the faces each feature reads, which it comes after whatever their priorities (owner reports 314, 315): an
 * edge lies where its two faces do, and a face where its moves leave it. Every face move or draft of a face it blends
 * round or reads by link, or of any face of a volume it blends whole; a shell comes after the face moves of every
 * face of the volumes it hollows, a draft after those of its faces, and a face move reads none. So a chamfer of an
 * extended face's edge comes after the extension, and a shell's walls keep their thickness round a face pulled out,
 * however either was added or listed, and the same elements give the same shape. A shell and a draft of the same
 * volume go by which was made first, as a shell and a blend do ([featureNeeds], owner report 374): walls of one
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
            is FaceMoveFeature, is FaceTurnFeature, is FaceConstraintFeature -> emptyList()
            is DraftFeature -> definition.faces.flatMap { of(moves, it.value) }
            is BlendFeature ->
                definition.edges.flatMap { ofFace(it.first.value) + ofFace(it.second.value) } +
                    definition.faces.flatMap { ofFace(it.value) } + definition.bodies.flatMap { ofBody(placing, it) }
            // Its walls lie within every outside face of the volumes it hollows, those it opens through or names.
            is ShellFeature ->
                (definition.bodies + definition.open.flatMap(::featuresIn).map { BodyId.of(it) }).distinct().flatMap { ofBody(moves, it) }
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
private fun featureNeeds(part: Part, active: List<Feature>, alsoNeeds: (Feature) -> List<FeatureId>): Map<FeatureId, Set<FeatureId>> {
    val ids = active.map { it.id }.toSet()
    val placing = placers(active)
    val base = active.associate { feature ->
        feature.id to (feature.dependencies() + alsoNeeds(feature) + placing(feature)).filter { it in ids && it != feature.id }.toSet()
    }
    val linked = active.filter { it.faceRead != null || it.definition.facesRead.isNotEmpty() || it.definition.bodiesRead.isNotEmpty() }
    if (linked.isEmpty()) return base
    val neededBy = base.entries.flatMap { (id, needed) -> needed.map { it to id } }.groupBy({ it.first }, { it.second })
    val made = active.withIndex().associate { (index, feature) -> feature.id to index }
    val byId = active.associateBy { it.id }
    val buildingOn = HashMap<ElementId, Set<FeatureId>>()
    // An element is made on its own and then taken in: a feature within it cannot follow one outside it that builds on
    // what the element holds, as a shell at the part's level of a body the element makes. The element comes first.
    val takenInFirst = { feature: Feature, other: Feature ->
        val around = feature.element?.let { listOf(it) + part.ancestors(it) }.orEmpty()
        val at = around.indexOf(other.element)
        // The element of the other's level that holds the feature: taken in there as one step.
        val step = if (other.element == null) around.lastOrNull() else around.getOrNull(at - 1)
        step != null && other.id in buildingOn.getOrPut(step) {
            val inside = part.within(step)
            reachable(active.filter { it.element in inside }.map { it.id }) { neededBy[it].orEmpty() }
        }
    }
    return base + linked.associate { feature ->
        val creators = listOfNotNull(feature.faceRead?.body?.creator) + feature.definition.facesRead.flatMap(::featuresIn) +
            feature.definition.bodiesRead.map { it.creator }
        val bodyScopes = creators.mapNotNull { byId[it]?.element }
        val reaching = (bodyScopes + bodyScopes.flatMap(part::ancestors)).toSet<ElementId?>() + null
        val buildsOnIt = reachable(listOf(feature.id)) { neededBy[it].orEmpty() }
        // Priority stays the user's say: a blend moved before the shell by priority is not held after it.
        val earlier = active.filter {
            made.getValue(it.id) < made.getValue(feature.id) && it.effect != Effect.CREATES && it.element in reaching &&
                it.id !in buildsOnIt && (feature.faceRead != null || it.priority <= feature.priority) && !takenInFirst(feature, it)
        }
        feature.id to base.getValue(feature.id) + earlier.map { it.id }
    }
}

/** The features reachable from any of [start] by [next], [start] among them. */
private fun reachable(start: List<FeatureId>, next: (FeatureId) -> List<FeatureId>): Set<FeatureId> {
    val seen = start.toHashSet()
    val pending = ArrayDeque(start)
    while (pending.isNotEmpty()) next(pending.removeLast()).filter(seen::add).forEach(pending::addLast)
    return seen
}

/** Kahn's order of [needs]' keys: of the steps whose needs are placed, the first by [precedence] goes next. */
private fun <T> kahn(needs: Map<T, Set<T>>, precedence: Comparator<T>): List<T> {
    val waiting = needs.mapValuesTo(HashMap()) { it.value.size }
    val neededBy = needs.entries.flatMap { (step, needed) -> needed.map { it to step } }.groupBy({ it.first }, { it.second })
    val ready = Heap(precedence)
    needs.keys.filter { waiting.getValue(it) == 0 }.forEach(ready::push)
    val order = ArrayList<T>(needs.size)
    while (ready.isNotEmpty()) {
        val next = ready.pop()
        order += next
        neededBy[next].orEmpty().forEach { step ->
            val left = waiting.getValue(step) - 1
            waiting[step] = left
            if (left == 0) ready.push(step)
        }
    }
    return order
}

/** A binary heap: the least item by [comparator] taken first, each push and pop costing the logarithm of its size. */
private class Heap<T>(private val comparator: Comparator<T>) {
    private val items = ArrayList<T>()

    fun isNotEmpty(): Boolean = items.isNotEmpty()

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
                val smallest = listOf(2 * parent + 1, 2 * parent + 2).filter { it < items.size }
                    .minWithOrNull { a, b -> comparator.compare(items[a], items[b]) }
                    ?.takeIf { comparator.compare(items[it], items[parent]) < 0 } ?: break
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
