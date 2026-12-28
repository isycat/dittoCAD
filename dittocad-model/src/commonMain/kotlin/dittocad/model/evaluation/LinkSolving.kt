package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Document
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.locationHolderOf
import dittocad.model.document.ofSketch
import dittocad.model.document.partFound
import dittocad.model.document.radiusOf
import dittocad.model.document.standsAsMade
import dittocad.model.document.withRadius
import dittocad.numbers.Notation
import kotlin.math.abs

/**
 * The links made by snapping an evaluation solves as it reaches what they hold, by the feature each holds, each number
 * written by [writes].
 */
class Solving(
    val links: Map<FeatureId, List<SnapLink>>,
    val writes: Notation,
    val elements: Map<ElementId, List<SnapLink>> = emptyMap(),
    val placed: Map<ElementId, Element> = emptyMap(),
    val anew: Map<FeatureId, Feature> = emptyMap(),
    /** The parameters the links may set or read as numbers, and those set in an earlier run. */
    val settable: Settable = Settable.NONE,
    /** The links holding each sketch's points and lines, which its solve holds as it is solved among the bodies. */
    val sketched: Map<FeatureId, List<SnapLink>> = emptyMap(),
) {
    /** Whether these solve nothing: no link holds a feature or an element, and nothing is placed or made anew. */
    val inert: Boolean get() = links.isEmpty() && elements.isEmpty() && placed.isEmpty() && anew.isEmpty()

    /**
     * Whether what these solve may be carried on with the steps that solved it ([LinkSolver.kept]): no parameter set. What
     * they place or make anew stands in the part ([placedIn]), edited there as by hand.
     */
    val carriable: Boolean get() = settable.parameters.isEmpty()

    /**
     * By element of [part], the volumes the links holding it, an element within it or a feature within it read, as
     * [read] gives them for each: each element's own and those of the elements around it.
     */
    fun volumesWithin(part: Part, read: (SnapLink) -> List<BodyId>): Map<ElementId, Set<BodyId>> {
        val within = LinkedHashMap<ElementId, MutableSet<BodyId>>()
        fun reading(element: ElementId?, held: List<SnapLink>) = element?.let { listOf(it) + part.ancestors(it) }.orEmpty()
            .forEach { scope -> held.forEach { link -> within.getOrPut(scope) { LinkedHashSet() } += read(link) } }
        elements.forEach { (id, held) -> reading(id, held) }
        links.forEach { (id, held) -> reading(part.featureOrNull(id)?.element, held) }
        return within
    }

    /** Whether these solve what [other] does, as it does: the same links, placings and parameters, written alike. */
    fun sameAs(other: Solving): Boolean = this === other || (inert && other.inert) ||
        (
            links == other.links && elements == other.elements && placed == other.placed && anew == other.anew &&
                settable == other.settable && writes == other.writes && sketched == other.sketched
            )

    /**
     * Whether these solve what [other] does, but for what each places or makes anew, which stands in the part each is
     * placed in ([placedIn]): the same links and parameters, written alike; those holding [measuring] may stand otherwise
     * off the same places.
     */
    fun solvesAs(other: Solving, measuring: Set<FeatureId> = emptySet()): Boolean = sameAs(other) ||
        (
            (links == other.links || linksBut(measuring) == other.linksBut(measuring)) && elements == other.elements &&
                settable == other.settable &&
                writes == other.writes &&
                sketched == other.sketched
            )

    // The links, those holding [measuring] standing on their places.
    private fun linksBut(measuring: Set<FeatureId>): Map<FeatureId, List<SnapLink>> =
        links + measuring.filter(links::containsKey).associateWith { id -> links.getValue(id).map { it.copy(offset = "") } }

    /** These but those holding [features] and [elements], which stand as they are written. */
    fun without(features: Set<FeatureId>, elements: Set<ElementId> = emptySet()): Solving = Solving(
        links - features,
        writes,
        this.elements - elements,
        placed - elements,
        anew - features,
        settable.without(features),
        sketched,
    )

    /** These, with [elements] placed, or [features] made anew, as their links put them, or the parameters [setting] says set. */
    fun placing(elements: List<Element>, features: List<Feature>, setting: Pair<FeatureId, Map<String, String>>? = null): Solving = Solving(
        links,
        writes,
        this.elements,
        placed + elements.associateBy { it.id },
        anew + features.associateBy { it.id },
        setting?.let { (by, values) -> settable.setting(by, values) } ?: settable,
        sketched,
    )

    /** These, for [part], each feature reading the parameter names [namesOf] gives: which parameter is which feature's own. */
    fun reading(part: Part, namesOf: (Feature) -> Set<String>): Solving =
        if (links.isEmpty()) this else Solving(links, writes, elements, placed, anew, settable.readBy(part, namesOf), sketched)

    /**
     * [part] with the elements and the features these placed or made anew in an earlier run standing as they put them,
     * and the parameters set as they set them.
     */
    fun placedIn(part: Part): Part = when {
        placed.isEmpty() && anew.isEmpty() -> settable.setIn(part)
        else -> settable.setIn(
            part.copy(
                elements = part.elements.map { placed[it.id] ?: it },
                features = part.features.map { anew[it.id] ?: it },
            ),
        )
    }

    companion object {
        val NONE = Solving(emptyMap(), Notation.DEFAULT)

        /** The links of [document] holding features and elements of part [part] to places on it, written by [writes]. */
        fun of(document: Document, part: PartId, writes: Notation): Solving {
            val (sketched, within) = document.snapLinks.filter { it.handle.part == part && it.to.part == part }
                .partition { it.handle.ofSketch }
            val held = document.partFound(part)
            return Solving(
                within.mapNotNull { link ->
                    when (val owner = link.handle.of) {
                        is HandleOwner.Feature -> owner.feature
                        // A face's place is held by what holds its location, which the run solves as it applies it.
                        is HandleOwner.Face -> held?.locationHolderOf(owner.face, owner.body)?.id
                        else -> null
                    }?.let { it to link }
                }.groupBy({ it.first }, { it.second }),
                writes,
                within.mapNotNull { link -> (link.handle.of as? HandleOwner.Element)?.let { it.element to link } }
                    .groupBy({ it.first }, { it.second }),
                settable = if (within.isEmpty() || held == null) Settable.NONE else Settable.of(document, held),
                sketched = sketched.groupBy { (it.handle.of as HandleOwner.Feature).feature },
            )
        }
    }
}

/**
 * What an evaluation's run solves of [solving]'s links, placed by [placements] with [parameters]: each feature a link
 * holds, as it reaches it, and each element of the part's own scope, as it is about to include it; and whether what they
 * reached stayed where it was.
 */
internal class LinkSolver(
    private val solving: Solving,
    private val placements: Placements,
    private val parameters: Map<String, Quantity>,
    /** The run's construction geometry, as it has placed it so far. */
    private val datums: Map<FeatureId, DatumGeometry>,
    private val sketchOn: SketchOn,
) {
    /** Each feature a link held, as solved where the run reached it: what it was applied as. */
    private val solved = LinkedHashMap<FeatureId, Feature>()

    /** Each feature whose links the run solved, as applied, with those links. */
    private val met = LinkedHashMap<FeatureId, Met>()

    /** Each element of the part's own scope whose links the run solved, as included, with those links. */
    private val placedMet = LinkedHashMap<ElementId, Pair<Element, List<SnapLink>>>()

    /** The bodies of the part made before the element of its own scope included last: what is around what it holds. */
    private var around: Map<BodyId, Body> = emptyMap()

    /** The elements links put otherwise than this run placed them, found so far: placed anew together. */
    private val placingAnew = ArrayList<Element>()
    private val placingAnewIds = LinkedHashSet<ElementId>()

    /** The features within elements links put otherwise than they are written, found so far: made anew together. */
    private val makingAnew = ArrayList<Feature>()

    /** The scopes, null the part's own, left unfinished by what is placed or made anew within them. */
    private val unfinished = LinkedHashSet<ElementId?>()

    /** The scopes holding a feature to be made anew by what it made, which go on to their end, and the bodies it made. */
    private val remade = LinkedHashSet<ElementId?>()
    private val stale = LinkedHashSet<BodyId>()

    /**
     * Element [element], to be included among [bodies], the bodies of its scope made so far, and for one within another
     * element, those around that one, where the links holding it put it; whether it is left out of this run. What the
     * run holds back to apply first, [settle] applies, unless its scope is unfinished. Where they put it otherwise than
     * it stands, what it holds, placed before any feature applies, is to be placed anew, and its scope is unfinished:
     * from then on the run leaves out each later element of that scope, looking only for more to place or make anew with
     * it, until a step of the scope that is no element's comes ([placedAnew]).
     */
    private fun placedAmong(element: Element, settle: () -> Unit, among: () -> Map<BodyId, Body>): Boolean {
        val scope = element.parent
        if (scope !in unfinished) settle()
        val bodies = among()
        if (scope == null) around = bodies
        val links = solving.elements[element.id]?.takeIf { !reachesRemade(it) } ?: return scope in unfinished
        val seen = if (scope == null) bodies else around + bodies
        val (now, used) = placeMeeting(element, links, reachedAmong(seen, scope), solving.writes)
        if (now != element && used.isNotEmpty()) {
            placingAnew += now
            placingAnewIds += now.id
            unfinished += scope
        }
        if (scope !in unfinished && used.isNotEmpty()) placedMet[element.id] = now to used
        return scope in unfinished
    }

    /**
     * What [make] makes of element [element] of [part], to be included where [placedAmong] places it; null where it is left
     * out. One left out of an unfinished scope is still made, to look within it for features to make anew, where it is
     * not placed anew itself and a link holds a feature within it. Where what it holds is placed or made anew it is left
     * unfinished, and with it the scope it is in. Included anew [alone], where a step taken up reaches it, it is null
     * where it is left out, as it is where its links or those of what is within it place or make anything anew, which the
     * run keeps looking for in the steps taken up after it, to be made again with them all as one going through every
     * step is; where nothing was found so, the run's solving is left as it was.
     */
    fun <T : Any> includedAmong(
        element: Element,
        part: Part,
        placing: Pair<() -> Unit, () -> Map<BodyId, Body>>,
        alone: Boolean = false,
        make: () -> T,
    ): T? {
        if (alone && !settled && !anewFound) return null
        val included = includedAmongNow(element, part, placing, make)
        // Where what is placed or made anew is found, the run looks on for more, as one going through every step does,
        // and is made again with them all where it ends ([placedAnew]).
        if (!alone || included != null || anewFound) return included
        unsettled(element.id)
        return null
    }

    /** Whether the run found any element to place or feature to make anew. */
    val anewFound: Boolean get() = placingAnew.isNotEmpty() || makingAnew.isNotEmpty()

    private fun <T : Any> includedAmongNow(
        element: Element,
        part: Part,
        placing: Pair<() -> Unit, () -> Map<BodyId, Body>>,
        make: () -> T,
    ): T? {
        val leftOut = placedAmong(element, placing.first, placing.second)
        val looks = element.id !in placingAnewIds &&
            part.within(element.id).let { inside -> part.features.any { it.element in inside && it.id in solving.links } }
        if (leftOut && !looks) return null
        val made = try {
            make()
        } catch (_: LeftUnfinished) {
            unfinished += element.parent
            null
        }
        return made?.takeIf { !leftOut }
    }

    // What including [element] alone found to place or make anew, forgotten: the run goes through every step instead.
    private fun unsettled(element: ElementId?) {
        placingAnew.clear()
        placingAnewIds.clear()
        makingAnew.clear()
        unfinished.clear()
        remade.clear()
        stale.clear()
        element?.let { placedMet -= it }
    }

    /**
     * Ends the run's [scope], null the part's own, where it is unfinished or holds a feature to be made anew by what it
     * made: an element's is [LeftUnfinished], for the scope around it to go on looking; the part's is made again with all
     * found placed or made anew ([PlacedAnew]).
     */
    fun ending(scope: ElementId?) {
        if (scope != null && (scope in unfinished || scope in remade)) throw LeftUnfinished()
        if (scope in remade) throw PlacedAnew(placingAnew.toList(), makingAnew.toList())
        placedAnew(scope)
    }

    /** Ends the run where [scope] is unfinished, to be made again with all found placed or made anew ([PlacedAnew]). */
    fun placedAnew(scope: ElementId?) {
        if (scope in unfinished) throw PlacedAnew(placingAnew.toList(), makingAnew.toList())
    }

    /**
     * [feature] as the links holding it put it, among [bodies], the bodies of its scope made so far, and for one within an
     * element, those around the element; null where it is left out. One within an element its links put otherwise is
     * made anew from what the element holds as written: what the element makes is kept by what is within it. It is left
     * out, its scope unfinished, and so is every later feature of that scope, the run only looking for more to make anew
     * with it. A feature of the part's own scope, where that is unfinished, ends the run first ([placedAnew]).
     */
    fun solvedAmong(feature: Feature, bodies: Map<BodyId, Body>): Feature? {
        val scope = feature.element
        if (scope == null) placedAnew(null)
        val links = solving.links[feature.id]?.takeIf { !reachesRemade(it) } ?: return feature.takeIf { scope !in unfinished }
        // Solved again where a run taken up reaches it again: what it met before stands no more.
        met -= feature.id
        solved -= feature.id
        val reached = reachedAmong(if (scope != null) around + bodies else bodies, scope)
        val meeting = feature.meeting(links, reached, solving.writes).takeIf { it.links.isNotEmpty() }
        if (meeting != null && meeting.parameters.isNotEmpty()) throw parametersSet(feature.id, meeting.parameters)
        if (scope != null && meeting != null && meeting.feature != feature) {
            makingAnew += meeting.feature
            unfinished += scope
        }
        if (scope in unfinished) return null
        meeting?.let { met[feature.id] = it }
        if (meeting != null && meeting.feature != feature) solved[feature.id] = meeting.feature
        return meeting?.feature ?: feature
    }

    /**
     * The run made again with [parameters] set as the links of [feature] set them; where a parameter was set in an
     * earlier run already, it would change again, so those links are left to the window ([SolvedPlaceMoved]).
     */
    private fun parametersSet(feature: FeatureId, parameters: Map<String, String>): RuntimeException =
        if (parameters.keys.any { it in solving.settable.parameters }) {
            SolvedPlaceMoved(setOf(feature))
        } else {
            PlacedAnew(parameters = feature to parameters)
        }

    /**
     * [feature], applied among [bodies] as for [solvedAmong], with the links holding what only it makes solved now that it
     * has made it ([made]), the bodies [making] among them. Where they put it otherwise, it is to be made anew as they put
     * it: its scope goes on, links reaching what it made left for the run that makes it anew, and ends with every one
     * found made anew together ([ending]). Where it is made anew so already and they would put it otherwise again, the
     * run is [SolvedPlaceMoved], leaving them to the window.
     */
    fun madeAmong(feature: Feature, bodies: Map<BodyId, Body>, making: Set<BodyId>) {
        val links = solving.links[feature.id]?.takeIf { !reachesRemade(it) } ?: return
        val reached = reachedAmong(if (feature.element != null) around + bodies else bodies, feature.element, applied = true)
        val made = feature.made(links, reached, solving.writes).takeIf { it.links.isNotEmpty() } ?: return
        if (made.feature == feature) {
            met[feature.id] = met[feature.id]?.let { Met(it.feature, it.links + made.links) } ?: made
            return
        }
        if (feature.id in solving.anew) throw SolvedPlaceMoved(setOf(feature.id))
        makingAnew += made.feature
        remade += feature.element
        stale += making
    }

    /** What the run solved so far, for another to go on from where it carries the steps that solved it ([resume]). */
    val kept: SolvedSoFar get() = SolvedSoFar(LinkedHashMap(met), LinkedHashMap(solved), LinkedHashMap(placedMet))

    /** Whether nothing solved so far leaves the run to place or make anything anew: what it solved may be carried on. */
    val settled: Boolean
        get() = placingAnew.isEmpty() && makingAnew.isEmpty() && unfinished.isEmpty() && remade.isEmpty()

    /**
     * Goes on from [kept], what another run solved of the steps this one takes as they stand, all but [applied], which
     * this one solved already: each solved anew where reached again.
     */
    fun resume(kept: SolvedSoFar, applied: FeatureId? = null) {
        kept.met.forEach { (id, meeting) -> if (id != applied) met[id] = meeting }
        kept.solved.forEach { (id, feature) -> if (id != applied) solved[id] = feature }
        placedMet.putAll(kept.placedMet)
    }

    /** Forgets what was resumed or solved so far, and found to place or make anew, for the run to begin again from its first step. */
    fun forget() {
        met.clear()
        solved.clear()
        placedMet.clear()
        unsettled(null)
    }

    /** The faces whose whole shape the links holding [feature] read ([Anchor.shapesRead]). */
    fun shapesReadOf(feature: FeatureId): List<FaceLink> = solving.links[feature]?.flatMap { it.to.shapesRead }?.distinct().orEmpty()

    /** Whether any of [links] reaches a body made by what is to be made anew: solved once that is. */
    private fun reachesRemade(links: List<SnapLink>): Boolean =
        stale.isNotEmpty() && links.any { link -> link.to.faces.any { it.body in stale } }

    /**
     * What the links holding [features] and [elements], within an element, read around it: where their places are, which
     * the element's result is kept by as well as by what it holds. Each its links hold where it is written is met here:
     * an element's result kept is not made again, so the run does not reach what it holds.
     */
    fun readWithin(features: List<Feature>, elements: List<Element>): List<String> = features.flatMap { feature ->
        val links = solving.links[feature.id].orEmpty()
        if (links.isNotEmpty()) {
            feature.meeting(links, reachedAmong(around, feature.element), solving.writes)
                .takeIf { it.links.isNotEmpty() && it.feature == feature && it.parameters.isEmpty() }?.let { met[feature.id] = it }
        }
        links.map { "${it.reached(around, parameters, datums, reachedAmong(around).sketched)?.first}" }
    } + elements.flatMap { element ->
        val links = solving.elements[element.id].orEmpty()
        if (links.isNotEmpty()) {
            placeMeeting(element, links, reachedAmong(around, element.parent), solving.writes)
                .takeIf { (now, used) -> used.isNotEmpty() && now == element }?.let { placedMet[element.id] = it }
        }
        links.map { "${it.reached(around, parameters, datums, reachedAmong(around).sketched)?.first}" }
    }

    /**
     * The links solved and the features changed to hold them, where [bodies], the part as made, has every place they
     * reached where it was when they were solved to it, and each feature changed was made, by its [outcomes]; where one
     * is not, as a later feature moving the face a place is on leaves it, the run is [SolvedPlaceMoved]. A feature or an
     * element of [part] standing as made whose location a link holds is given its middle among [bodies] for its origin
     * and placed anew where the link puts it from there ([PlacedAnew]), as the window's first drag of its handle places it.
     */
    fun heldAmong(bodies: Map<BodyId, Body>, outcomes: Map<FeatureId, FeatureOutcome>, part: Part): LinksSolved {
        val (features, elements) = centredAmong(bodies, part::featureOrNull) to elementCentredAmong(bodies, part)
        if (features.isNotEmpty() || elements.isNotEmpty()) throw PlacedAnew(elements, features)
        val reached = reachedAmong(bodies, applied = true)
        val changed = solved + solving.anew.filterKeys { it in met }
        // A number solved that its feature cannot be made with, as a face moved past the faces round it, is left to the window.
        val apart = met.filter { (id, meeting) ->
            // A cutting plane may cut away the very place it stands on: it stands where that was as it cut.
            val cuts = (meeting.feature.definition as? ConstructionFeature)?.cutting != null
            (id in changed && outcomes[id] is FeatureOutcome.Failed) ||
                (!cuts && meeting.movedAmong(reachedAmong(bodies, meeting.feature.element, applied = true)))
        }.keys
        val elementsApart = placedMet.filter { (_, placing) ->
            val (element, links) = placing
            placeMeeting(element, links, reachedAmong(bodies, element.parent, applied = true), solving.writes) != placing
        }.keys
        if (apart.isNotEmpty() || elementsApart.isNotEmpty()) throw SolvedPlaceMoved(apart, elementsApart)
        if (met.isEmpty() && placedMet.isEmpty()) return LinksSolved.NONE
        val held = met.values.flatMapTo(LinkedHashSet()) { it.links } + placedMet.values.flatMap { it.second }
        return LinksSolved(changed, held, solving.placed.filterKeys { it in placedMet }, solving.settable.setBy(met.keys))
    }

    /**
     * Each of [features] standing as made, not made anew yet, given its middle among [bodies] for its origin and its
     * location where the links holding it put it from there, all at once; none where none of them moves one.
     */
    private fun centredAmong(bodies: Map<BodyId, Body>, features: (FeatureId) -> Feature?): List<Feature> =
        solving.links.entries.mapNotNull { (id, links) ->
            val made = features(id)?.takeIf { it.standsAsMade && id !in solving.anew } ?: return@mapNotNull null
            val reached = reachedAmong(bodies, made.element, applied = true)
            val centred = middleMadeBy(id, bodies)?.let { made.centredAt(it, reached.place) } ?: return@mapNotNull null
            links.fold(centred) { now, link -> now.locationSolved(link, reached, solving.writes) ?: now }.takeIf { it != centred }
        }

    /** As [centredAmong], each element of [part] standing as made, placed where its links put it, where its scope stands. */
    private fun elementCentredAmong(bodies: Map<BodyId, Body>, part: Part): List<Element> =
        solving.elements.entries.mapNotNull { (id, links) ->
            val element = part.elementsById[id]?.takeIf { it.standsAsMade && id !in solving.placed } ?: return@mapNotNull null
            val reached = reachedAmong(bodies, element.parent, applied = true)
            val centred =
                middleMadeWithin(part, id, bodies)?.let { element.centredAt(it, reached.place) } ?: return@mapNotNull null
            placeMeeting(centred, links, reached, solving.writes).first.takeIf { it != centred }
        }

    /** Whether the links met would put the feature otherwise where the run has [reached]. */
    private fun Met.movedAmong(reached: RunSoFar): Boolean {
        val meeting = feature.meeting(links, reached, solving.writes)
        val made = meeting.feature.made(links - meeting.links.toSet(), reached, solving.writes)
        return made.feature != feature || meeting.parameters.isNotEmpty() || (meeting.links + made.links).toSet() != links.toSet()
    }

    private fun reachedAmong(bodies: Map<BodyId, Body>, scope: ElementId? = null, applied: Boolean = false) =
        RunSoFar(bodies, placements.of(scope), parameters, sketchOn, applied, solving.settable, datums)
}

/**
 * The links made by snapping an evaluation solved: each feature it changed to hold them, as it applied it, and every
 * link it [held], changed or already holding. The window follows only the links it did not hold.
 */
class LinksSolved(
    val features: Map<FeatureId, Feature>,
    val held: Set<SnapLink>,
    val elements: Map<ElementId, Element> = emptyMap(),
    /** The part's own parameters it set, each to the number written. */
    val parameters: Map<String, String> = emptyMap(),
) {
    /** Whether it changed nothing to hold them. */
    val changedNone: Boolean get() = features.isEmpty() && elements.isEmpty() && parameters.isEmpty()

    companion object {
        val NONE = LinksSolved(emptyMap(), emptySet())
    }
}

/**
 * What a run solved of the links holding its features and elements: each feature as [met], each changed to hold them,
 * [solved], and each element of the part's own scope as its links placed it, with them, [placedMet].
 */
internal class SolvedSoFar(
    val met: Map<FeatureId, Met>,
    val solved: Map<FeatureId, Feature>,
    val placedMet: Map<ElementId, Pair<Element, List<SnapLink>>>,
)

/** A feature as the links it [links] met put it, and the [parameters] they set, each to the number written. */
internal class Met(val feature: Feature, val links: List<SnapLink>, val parameters: Map<String, String> = emptyMap())

/**
 * The places links held [features] and [elements] to moved after they applied: the run is made again without solving
 * them.
 */
internal class SolvedPlaceMoved(val features: Set<FeatureId>, val elements: Set<ElementId> = emptySet()) :
    RuntimeException("a place a link was solved to moved after it")

/** What an element holds is placed or made anew: the element is left out of this run, the scope around it going on. */
internal class LeftUnfinished : RuntimeException("an element was left unfinished")

/**
 * Links put [elements] otherwise than the run placed them, or [features], within an element or once they have made what
 * they hold, otherwise than they are written, or set [parameters] of the part, by the feature whose links set them: the
 * run is made again with them standing there, or them set.
 */

internal class PlacedAnew(
    val elements: List<Element> = emptyList(),
    val features: List<Feature> = emptyList(),
    val parameters: Pair<FeatureId, Map<String, String>>? = null,
) : RuntimeException("links placed a thing anew")

/**
 * Where a sketch lies among a part's bodies and how it is solved there, as the window is shown it: its plane and its
 * points; null where it is not placed.
 */
internal fun interface SketchOn {
    fun of(sketch: FeatureId, bodies: Map<BodyId, Body>): Pair<Frame, SketchGeometry>?
}

/**
 * What a run has made when it reaches a feature: its [bodies], where its scope stands, [place], and the values in scope;
 * [applied] where the feature has applied to them, as at the end of the run.
 */
internal class RunSoFar(
    val bodies: Map<BodyId, Body>,
    val place: Transform,
    val parameters: Map<String, Quantity>,
    val sketchOn: SketchOn,
    val applied: Boolean = false,
    /** The parameters a link holding a number written as one may set, or read as a number. */
    val settable: Settable = Settable.NONE,
    /** Construction geometry placed so far: the planes a feature may be reflected in. */
    val datums: Map<FeatureId, DatumGeometry> = emptyMap(),
) {
    /** The points of the sketches placed among [bodies], each sketch solved there once as it is first asked. */
    val sketched: SketchPoints by lazy {
        val solved = LinkedHashMap<FeatureId, Pair<Frame, SketchGeometry>?>()
        SketchPoints { sketch, point ->
            // A free point off the plane at its height, as the sketch solved it.
            solved.getOrPut(sketch) { sketchOn.of(sketch, bodies) }?.let { (frame, geometry) -> geometry.at(point)?.let(frame::toWorld) }
        }
    }
}

/**
 * This feature with the numbers [links] hold brought to where their places are among what the run has [reached], each
 * written by [writes], with the links it met: the same number, written the same way, as the window's drag of the handle
 * to that place writes. A link the model does not solve yet, and one whose place is not among the bodies, is left to the
 * window, which follows it once the evaluation is shown.
 */
internal fun Feature.meeting(links: List<SnapLink>, reached: RunSoFar, writes: Notation): Met {
    val met = links.sortedBy { it.solvingRank }.fold(Met(this, emptyList())) { met, link -> met.solving(link, reached, writes) }
    // An aim turns it about its own Z after its location was solved, its angles written as the notation keeps them: its
    // location is solved once more where it then stands, so solving it again finds it where it is (a plane tangent to an
    // upright cylinder, its x along the axis, was left to the window).
    val aimed = met.links.any { it.handle.names == listOf(HandleNames.AIMING) } && met.feature.rotation != rotation
    val settled = if (!aimed) {
        met
    } else {
        links.filter { it.holdsBeyondRotation }.fold(Met(met.feature, met.links)) { again, link ->
            (again.feature.locationSolved(link, reached, writes) ?: again.feature.faceLocationSolved(link, reached, writes))
                ?.let { Met(it, again.links) } ?: again
        }
    }
    return parametersSetBy(this, settled, reached, writes)
}

/** This meeting with [link] solved too, where the model solves it. */
private fun Met.solving(link: SnapLink, reached: RunSoFar, writes: Notation): Met = (
    feature.sizeSolved(link, reached, writes) ?: feature.faceMoveSolved(link, reached, writes)
        ?: feature.rotationSolved(link, reached, writes)
        ?: feature.locationSolved(link, reached, writes)
        ?: feature.faceLocationSolved(link, reached, writes)
    )?.let { Met(it, links + link) } ?: this

/**
 * This extrusion with the size [link] holds brought to the link's place, standing the link's offset off it, as long as
 * that leaves it a size; null where it is not one the model solves. Its distance moves its end along its plane's normal,
 * a rectangle's width and height its far sides, a circle's radius its side out from its axis. Only a size written as a
 * number is solved so: the place of what the size moves is then its numbers', its sketch's, its scope's, its own
 * location's, rotation's and growth's and its mirror plane's alone, a grown one's moving as many times as far.
 */
private fun Feature.sizeSolved(link: SnapLink, reached: RunSoFar, writes: Notation): Feature? {
    val extrude = (definition as? ExtrudeFeature)?.takeIf { link.holdsOneOf(this) } ?: return null
    val motion = ownMotion(reached) ?: return null
    val (place, standingOff) = link.reached(reached.bodies, reached.parameters, reached.datums, reached.sketched) ?: return null
    // What its sizes move is carried by its own place and growth: the place, and how far off it, taken back to where it is made.
    val point = motion.back.point(place)
    val off = standingOff / motion.growth
    val name = link.handle.names.single()
    val solved = when (name) {
        HandleNames.DISTANCE -> extrude.takeIf { it.extent == Extent.Distance }?.let { distanceSolved(it, point, off, reached, writes) }
        HandleNames.WIDTH, HandleNames.HEIGHT -> sideSolved(extrude, name == HandleNames.WIDTH, point to off, reached, writes)
        HandleNames.WIDTH_START, HandleNames.HEIGHT_START ->
            startSolved(extrude, name == HandleNames.WIDTH_START, point to off, reached, writes)
        HandleNames.RADIUS -> radiusSolved(extrude, point, off, reached, writes)
        else -> null
    } ?: return null
    return if (solved == extrude) this else copy(definition = solved)
}

/** [extrude] with its distance bringing its end to [point], [off] beyond it. */
private fun distanceSolved(extrude: ExtrudeFeature, point: Vec3, off: Double, reached: RunSoFar, writes: Notation): ExtrudeFeature? {
    // A number the window's drag sets as written: a parameter or a formula it sets otherwise, or not at all.
    val distance = reached.heldValue(extrude.distance) ?: return null
    val (frame, middle) = placementOf(extrude, reached) ?: return null
    val (normal, way) = frame.z to if (distance < 0.0) -1.0 else 1.0
    // Worked out step by step as the window's handle works it out, so the two write the very same number.
    val at = middle + normal * distance
    val reaching = abs(distance) + ((point - at) dot (normal * way)) + off
    if (reaching <= 0.0) return null
    return extrude.copy(distance = writes.length(distance + way * (reaching - abs(distance))))
}

/** [extrude] with its rectangle's width, or else its height, bringing its far side to [place]'s point, its offset beyond it. */
private fun sideSolved(
    extrude: ExtrudeFeature,
    width: Boolean,
    place: Pair<Vec3, Double>,
    reached: RunSoFar,
    writes: Notation,
): ExtrudeFeature? {
    val rectangle = extrude.profile as? ProfileDefinition.Rectangle ?: return null
    val size = reached.heldValue(if (width) rectangle.width else rectangle.height) ?: return null
    val frame = placementOf(extrude, reached)?.first ?: return null
    val other = reached.lengthOf(if (width) rectangle.height else rectangle.width) ?: return null
    val distance = reached.lengthOf(extrude.distance) ?: return null
    val (point, off) = place
    val (along, across) = if (width) frame.x to frame.y else frame.y to frame.x
    val at = frame.origin + along * size + across * (other * HALF) + frame.z * distance * HALF
    val reaching = size + ((point - at) dot along) + off
    val written = writes.length(size + (reaching - size))
    return extrude.copy(profile = if (width) rectangle.copy(width = written) else rectangle.copy(height = written)).takeIf {
        reaching > 0.0
    }
}

/**
 * [extrude] with its rectangle's near side, at its origin, across its width or else its height, brought to [place]'s
 * point, its offset beyond it: its origin moves with that side and its far side stays, as the window's drag of the side
 * sets them, each origin coordinate the side moves along written as a number.
 */
private fun startSolved(
    extrude: ExtrudeFeature,
    width: Boolean,
    place: Pair<Vec3, Double>,
    reached: RunSoFar,
    writes: Notation,
): ExtrudeFeature? {
    val rectangle = extrude.profile as? ProfileDefinition.Rectangle ?: return null
    val size = reached.heldValue(if (width) rectangle.width else rectangle.height) ?: return null
    val frame = placementOf(extrude, reached)?.first ?: return null
    val out = (if (width) frame.x else frame.y) * -1.0
    val (point, off) = place
    val reaching = size + ((point - frame.origin) dot out) + off
    if (reaching <= 0.0) return null
    // Its origin is written in its scope's own coordinates, which the scope's place turns.
    val own = reached.place.inverse().direction(out)
    val origin = extrude.origin.mapIndexed { axis, written ->
        val along = own.component(axis)
        if (abs(along) <=
            SIDE_ON
        ) {
            written
        } else {
            reached.heldValue(written)?.let { writes.length(it + along * (reaching - size)) } ?: return null
        }
    }
    val written = writes.length(size + (reaching - size))
    val profile = if (width) rectangle.copy(width = written) else rectangle.copy(height = written)
    return extrude.copy(profile = profile, origin = origin)
}

internal fun Vec3.component(axis: Int): Double = when (axis) {
    0 -> x
    1 -> y
    else -> z
}

// A side square to an axis, within this, does not move along it.
private const val SIDE_ON = 1e-6

/** [extrude] with its circle's radius bringing its side out to [point], [off] beyond it. */
private fun radiusSolved(extrude: ExtrudeFeature, point: Vec3, off: Double, reached: RunSoFar, writes: Notation): ExtrudeFeature? {
    val radius = reached.heldValue(radiusOf(extrude.profile) ?: return null) ?: return null
    val (frame, _) = placementOf(extrude, reached) ?: return null
    val offset = point - frame.origin
    val reaching = (offset - frame.z * (offset dot frame.z)).length + off
    if (reaching <= 0.0) return null
    return extrude.copy(profile = withRadius(extrude.profile, writes.length(radius + (reaching - radius))))
}

/** What [written] comes to as a length where it is a number alone: a parameter or a formula, which a drag sets otherwise, is none. */
internal fun numberOf(written: String): Double? = evaluateExpression(written.trim(), emptyMap()).length()

/**
 * This face move with its distance as [link] holds it: its face brought along its outward normal to the link's place,
 * standing the link's offset off it; null where it is not one the model solves. Only a move of one flat face alone, by a
 * distance written as a number, is solved so: the face then moves by its distance alone.
 */
private fun Feature.faceMoveSolved(link: SnapLink, reached: RunSoFar, writes: Notation): Feature? {
    val move = (definition as? FaceMoveFeature)?.takeIf {
        link.holdsDistanceOf(this) && it.others.isEmpty() && it.rotations.isEmpty() && it.locations.isEmpty()
    } ?: return null
    val distance = reached.heldValue(move.distance) ?: return null
    val (point, off) = link.reached(reached.bodies, reached.parameters, reached.datums, reached.sketched) ?: return null
    val face = (move.body?.let { listOfNotNull(reached.bodies[it]) } ?: reached.bodies.values)
        .mapNotNull { it.faceOfName(FaceName(move.face.value)) }.singleOrNull() ?: return null
    val plane = (face.surface as? Plane)?.frame ?: return null
    // Before the move applies its face stands where it started; once it has, its distance out from there.
    val from = if (reached.applied) distance else 0.0
    val written = writes.length(from + ((point - plane.origin) dot face.normalAt(plane.origin)) + off)
    return if (written == move.distance) this else copy(definition = move.copy(distance = written))
}

/** Whether this link holds one size of [feature]. */
private fun SnapLink.holdsOneOf(feature: Feature): Boolean =
    handle.of == HandleOwner.Feature(feature.id) && handle.names.size == 1 && handle.from.isEmpty()

private fun SnapLink.holdsDistanceOf(feature: Feature): Boolean =
    holdsOneOf(feature) && handle.names.single() == HandleNames.DISTANCE && !feature.moved

/** How this feature's reflection, growth and own place carry what it makes where [reached]'s scope stands ([motionIn]). */
private fun Feature.ownMotion(reached: RunSoFar): OwnMotion? = motionIn(reached.place, reached.parameters, reached.bodies, reached.datums)

internal val Transform.onlyShifts: Boolean get() = this == Transform.translation(translation)

/** Where this link's place is among [bodies], with how far it stands off it; null while any face it names is not among them. */
internal fun SnapLink.reached(
    bodies: Map<BodyId, Body>,
    parameters: Map<String, Quantity>,
    datums: Map<FeatureId, DatumGeometry> = emptyMap(),
    points: SketchPoints = SketchPoints.NONE,
): Pair<Vec3, Double>? {
    if (to.faces.any { it.body !in bodies }) return null
    if (offset.isBlank()) return to.point(bodies, datums, points)?.let { it to 0.0 }
    val amount = evaluateExpression(offset, parameters).valueOrNull() ?: return null
    if (!along) {
        return amount.takeIf { it.dimension == Dimension.LENGTH }?.let { length ->
            to.point(bodies, datums, points)?.let { it to length.value }
        }
    }
    if (amount.dimension != Dimension.NONE) return null
    val at = when (to) {
        is Anchor.OnEdge -> to.copy(along = amount.value)
        is Anchor.Between -> to.copy(share = amount.value)
        else -> return null
    }
    return at.point(bodies, datums, points)?.let { it to 0.0 }
}

/**
 * The plane [extrude]'s profile lies in and the middle of what it sweeps there, as the run has [reached] it: a rectangle's
 * or a circle's on its own plane, its scope's shift added; a sketch's where the sketch lies, at the middle of its points;
 * an outline's, or a face's as it is swept, at the middle of the box round it.
 */
private fun placementOf(extrude: ExtrudeFeature, reached: RunSoFar): Pair<Frame, Vec3>? = when (val profile = extrude.profile) {
    is ProfileDefinition.Sketched -> reached.sketchOn.of(profile.sketch, reached.bodies)?.takeIf { (_, geometry) ->
        geometry.points.isNotEmpty()
    }
        ?.let { (frame, geometry) -> frame to lifted(frame, geometry.middle) }
    is ProfileDefinition.Drawn -> drawnAt(extrude, reached)
    // A face's outline as the extrusion sweeps it where the run reaches it, as the window places it from the result.
    is ProfileDefinition.Face -> sweptOutlineOf(profile.link, reached.bodies)?.placement()
    is ProfileDefinition.Frozen -> profile.placement()
}

/**
 * Where [extrude]'s rectangle or circle is drawn: on its plane at its origin, and the middle of what it sweeps, carried
 * where its scope stands, as the run builds it at its own origin and places it there.
 */
private fun drawnAt(extrude: ExtrudeFeature, reached: RunSoFar): Pair<Frame, Vec3>? {
    val (x, y, z) = extrude.origin.map { reached.lengthOf(it) ?: return null }
    val origin = Vec3(x, y, z)
    val frame = frameOn(extrude.plane, origin)
    val profile = extrude.profile
    val middle = if (profile is ProfileDefinition.Rectangle) {
        val width = reached.lengthOf(profile.width)
        val height = reached.lengthOf(profile.height)
        if (width == null || height == null) null else origin + frame.x * (width * HALF) + frame.y * (height * HALF)
    } else {
        origin
    }
    return middle?.let { frame.transformed(reached.place) to reached.place.point(it) }
}

/** What [expression] comes to as a length with the values in scope. */
internal fun RunSoFar.lengthOf(expression: String): Double? = evaluateExpression(expression, parameters).length()

private fun Checked<Quantity>.length(): Double? = valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value

private const val HALF = 0.5

/**
 * This part with each feature [evaluation] solved a link of as it applied it, each element as it included it, and each
 * parameter of its own as the links set it; this very part where it solved none.
 */
fun Part.solvedAs(evaluation: Evaluation): Part = when {
    evaluation.links.changedNone -> this
    else -> copy(
        features = features.map { evaluation.solved[it.id] ?: it },
        elements = if (evaluation.links.elements.isEmpty()) elements else elements.map { evaluation.links.elements[it.id] ?: it },
    ).let { solved -> evaluation.links.parameters.entries.fold(solved) { part, (name, value) -> part.withParameter(name, value) } }
}

/**
 * What [attempt] evaluates of [part], with [solving]'s links, solving every link it can as it goes. Where links put an
 * element of the part's own scope, a feature within an element, or a feature by what it made, otherwise than it stands,
 * or set a parameter of the part's own, evaluated again with it standing there, or set, its links solved, what it holds
 * or what reads it made anew from there and all else as it was made, from the caches.
 * Where a place a link was solved to moved after what the link holds was made, as a later feature changing the face it
 * is on moves it, evaluated again leaving those links to the window, which follows them to where their places end up.
 */
internal fun placedSolved(part: Part, solving: Solving, attempt: (Part, Solving) -> Evaluation?): Evaluation? = try {
    attempt(solving.placedIn(part), solving)
} catch (placed: PlacedAnew) {
    placedSolved(part, solving.placing(placed.elements, placed.features, placed.parameters), attempt)
} catch (moved: SolvedPlaceMoved) {
    placedSolved(part, solving.without(moved.features, moved.elements), attempt)
}
