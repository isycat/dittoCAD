package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.document.measured
import dittocad.model.document.unlinkingSnap
import dittocad.model.evaluation.OrderStep
import dittocad.model.evaluation.ScopeOrder
import dittocad.model.evaluation.centreAt
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.featuresIn
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.linkReads
import dittocad.model.evaluation.linkWouldCycle
import dittocad.model.evaluation.orderOf
import dittocad.model.evaluation.partPlaceReads
import dittocad.model.evaluation.planePointAt
import dittocad.model.evaluation.point
import dittocad.model.evaluation.reads
import dittocad.viewport.FaceKey
import kotlin.math.abs

/** The answers "Create link?" takes: Always and Never also set how later snaps link. */
enum class LinkAnswer {
    NEVER,
    NO,
    ALWAYS,
    YES,
    ;

    val label: String get() = when (this) {
        NEVER -> Language.spoken.never()
        NO -> Language.spoken.no()
        ALWAYS -> Language.spoken.always()
        YES -> Language.spoken.yes()
    }
}

/** What a snap brought a handle to: [point], on what [on] says, and for a principal plane, which [plane]. */
class SnapTarget(val point: Vec3, val on: Snapped, val plane: OriginPlane? = null)

/**
 * After a snap brought [handles], of [feature] or, null, of an element or a part, to [target]: links them to it as the
 * settings say, asking, making the link at once, or not. Nothing is offered where the place snapped to cannot be named
 * so it lasts, or is on what the handles move, which a link would chase.
 */
fun Session.offerLink(feature: FeatureId?, handles: List<Handle>, target: SnapTarget, from: Vec3 = Vec3.ZERO) {
    val linking = snapLinkChoice.linking
    if (linking == SnapLinking.NEVER) return
    val handle = snappedHandleOf(feature, handles)?.let {
        if (from == Vec3.ZERO) it else it.copy(from = listOf(from.x, from.y, from.z))
    } ?: return
    // A volume the handle makes moves with it; a place on a face it only trims or cuts is still the face's maker's.
    val anchor = anchorOf(target, { part, body -> wouldCycle(handle, part, setOf(body.creator)) }) { part, anchor ->
        wouldCycle(handle, part, anchor.reads() - owned(handle))
    } ?: return
    val link = SnapLink(handle, anchor)
    if (linking == SnapLinking.ALWAYS) linking(link) else linkOffer = link
}

/**
 * Ties [link] to the place [target] names instead of its own, as an edit, keeping what it holds and its
 * offset (CON-04, Link again; Model: links): its place gone, it holds again. Nothing changes where the place cannot be
 * named so it lasts, or the link would chase what it moves.
 */
internal fun Session.tiedAgain(link: SnapLink, target: SnapTarget) {
    val anchor = anchorOf(target, { part, body -> wouldCycle(link.handle, part, setOf(body.creator)) }) { part, anchor ->
        wouldCycle(link.handle, part, anchor.reads() - owned(link.handle))
    } ?: return
    changeDocument(document.copy(snapLinks = document.snapLinks.map { if (it == link) link.copy(to = anchor) else it }))
}

/** Makes [link] part of the last edit; one it replaces, of the same numbers, is said in the heads-up as let go. */
private fun Session.linking(link: SnapLink) {
    val next = document.linkingSnap(link)
    document.snapLinks.filter { it !in next.snapLinks }.takeIf { it.isNotEmpty() }
        ?.let { gone -> view.letGo = (view.letGo + gone.map(document::measured)).distinct() }
    amended = next
}

/**
 * Links the length of [owner]'s handle [name] to face [to] at [drawn], a point of its surface where it is drawn, standing
 * [offset] off it, as part of the last edit: a face held to another is a link, as any snap makes. False where the face
 * cannot be named so it lasts, or a link would chase what it moves.
 */
internal fun Session.linkingTo(to: FaceKey, owner: FeatureId, name: String, drawn: Vec3, offset: String): Boolean {
    val handle = SnappedHandle(active, HandleOwner.Feature(owner), listOf(name))
    val chases = { reads: Set<FeatureId> -> wouldCycle(handle, active, reads) }
    val anchor = to.anchorAt(active, drawn, evaluation.bodies.laidOutView())
        ?.takeUnless { chases(setOf(BodyId(to.body).creator)) || chases(it.reads() - owned(handle)) }
        ?: return false
    amended = document.linkingSnap(SnapLink(handle, anchor, offset))
    return true
}

/** Whether [link] would read what reads what it moves: a cycle, which it would chase. */
internal fun Session.linkCycles(link: SnapLink): Boolean = wouldCycle(link.handle, link.to.part, link.to.reads() - owned(link.handle))

/** Makes [links] again, as an edit: what they hold follows their places once more. */
fun Session.keepLinks(links: List<SnapLink>) {
    view.letGo = emptyList()
    changeDocument(links.fold(document) { next, link -> next.linkingSnap(link) })
}

/** Answers the link the last snap offers: Yes and Always make it, as part of the snap; Always and Never are kept. */
fun Session.answerLink(answer: LinkAnswer) {
    val link = linkOffer ?: return
    linkOffer = null
    when (answer) {
        LinkAnswer.ALWAYS -> snapLinkChoice.choose(SnapLinking.ALWAYS)
        LinkAnswer.NEVER -> snapLinkChoice.choose(SnapLinking.NEVER)
        LinkAnswer.YES, LinkAnswer.NO -> Unit
    }
    if (answer == LinkAnswer.ALWAYS || answer == LinkAnswer.YES) {
        linking(link)
        // Making the link ends the move it was offered by, as confirming it.
        if (view.tool != null) applyMove()
    }
}

/** Removes [link], as an edit: what it held stays where it is now. */
fun Session.unlinkSnap(link: SnapLink) = changeDocument(document.unlinkingSnap(link))

/**
 * The document with every link made by snapping moving its handle to where its place is now, by the handle's own
 * drag, written to the micrometre as a snap writes it, and a link whose handle's owner is gone dropped; null where
 * nothing changes. A link waits while its place or its handle is not there, or its size cannot reach.
 */
internal fun Session.linksFollowed(): Document? {
    val kept = document.copy(snapLinks = document.snapLinks.filter(::ownerThere))
    val next = kept.snapLinks.fold(kept) { followed, link -> following(followed, link) ?: followed }
    return next.takeIf { it != document }
}

/**
 * [next] without the link parts it overrides: those of whose numbers it writes any otherwise than it is now. Whatever
 * sets a number a link holds, a drag, a typed value, a parameter or a script, lets go of the part of the link that holds
 * it, and the number stays as it was set; the rest of the link holds on (CON-04: an edit breaks only the parts it must).
 * The heads-up says what was let go.
 */
internal fun Session.releasing(next: Document): Document {
    val kept = next.snapLinks.mapNotNull { link -> if (link in document.snapLinks) heldPartOf(link, next) else link }
    if (kept == next.snapLinks) return next
    // A link let go, whole or in part, is said in the heads-up, with a way to keep it.
    val gone = next.snapLinks.filter { it !in kept }
    view.letGo = (view.letGo + gone.map(next::measured)).distinct()
    return gone.fold(next, Document::unlinkingSnap).copy(snapLinks = kept)
}

// [link] as far as [next] leaves the numbers it holds as they are: each written as a follow writes it, which leaves the
// document as it is, leaves [next] as it is too. Whole where it leaves them all, without the handles whose numbers it
// writes otherwise, or null where it writes all of them otherwise.
private fun Session.heldPartOf(link: SnapLink, next: Document): SnapLink? {
    val feature = (link.handle.of as? HandleOwner.Feature)?.feature
    val moved = handlesOf(this, link.handle.part, link.handle.of).filter { it.name in link.handle.names }.filterNot { handle ->
        handle.drag(handle.length) { length -> Units.shown.length(length) }.orEmpty().all { change ->
            val now = listOf(change)
            dragged(document, feature, now) != document || dragged(next, feature, now) == next
        }
    }.mapTo(HashSet()) { it.name }
    val held = link.handle.names.filterNot { it in moved }
    return when {
        moved.isEmpty() -> link
        held.isEmpty() -> null
        else -> link.copy(handle = link.handle.copy(names = held))
    }
}

internal fun Session.following(document: Document, link: SnapLink): Document? {
    // A link the evaluation solved as it went holds in the result shown: following it again would make another run.
    if (heldByEngine(link)) return null
    if (link.parallel) return parallelFollowed(document, link)
    val all = handlesOf(this, link.handle.part, link.handle.of)
    val handles = link.handle.names.mapNotNull { name -> all.firstOrNull { it.name == name } }
    val point = placeNow(link)?.let { place ->
        // A point held other than the origin stands where it does from it, in what moves' own axes as they are turned now.
        val (x, y, z) = link.handle.from.takeIf { it.size == AXES } ?: return@let place
        moverOf(link.handle)?.let { place - placeOf(it, document).direction(Vec3(x, y, z)) } ?: place
    }
    // A link at a distance stands off its place by that, along the handle.
    val off = document.measured(link).offset.takeIf { it.isNotBlank() }?.let { offset ->
        quantityOf(offset, resultOf(link.handle.part).evaluation.parameters.inScope, Dimension.LENGTH)?.value ?: return null
    } ?: 0.0
    val changes = point?.takeIf { handles.size == link.handle.names.size }?.let { place ->
        handles.map { handle ->
            handle.larger(handle.lengthReaching(place), off).takeIf(handle::canBe)
                ?.let { handle.drag(it) { length -> Units.shown.length(length) } }
        }
    }?.takeIf { null !in it }?.flatMap { it.orEmpty() }
    return changes?.let { dragged(document, (link.handle.of as? HandleOwner.Feature)?.feature, it) }
}

/** Where [link]'s place is in its part's evaluation shown now; null while what it names is not there. */
private fun Session.placeNow(link: SnapLink): Vec3? =
    resultOf(link.to.part).evaluation.let { link.to.point(it.bodies.laidOutView(), it.datums) }

/** Whether the engine solved [link] as it went: in its part's evaluation, or where it placed the parts. */
private fun Session.heldByEngine(link: SnapLink): Boolean =
    link in resultOf(link.handle.part).evaluation.links.held || link in placing?.placed?.held.orEmpty()

/** What moves [handle]'s numbers. */
private fun moverOf(handle: SnappedHandle): Mover? = when (val owner = handle.of) {
    is HandleOwner.Feature -> Mover.Volume(owner.feature)
    is HandleOwner.Element -> Mover.Element(owner.element)
    is HandleOwner.Face -> Mover.Face(owner.face, owner.body)
    HandleOwner.Part -> Mover.Part(handle.part)
}

private const val AXES = 3

private fun Session.ownerThere(link: SnapLink): Boolean {
    val part = document.partsById[link.handle.part] ?: return false
    return when (val owner = link.handle.of) {
        is HandleOwner.Feature -> owner.feature in part.featurePlaces
        is HandleOwner.Element -> owner.element in part.elementsById
        // A face's link waits while the face is not there, as a link waits for its place.
        is HandleOwner.Face -> true
        HandleOwner.Part -> true
    }
}

/**
 * The handle [handles] are, by what owns the numbers they set and their names: a face move's the snap made by the
 * extension or cut it is now, a feature's by [feature]; null where they set nothing.
 */
private fun Session.snappedHandleOf(feature: FeatureId?, handles: List<Handle>): SnappedHandle? {
    val targets = handles.flatMap { (it.moves as? Moves.Numbers)?.terms.orEmpty() }.map(Term::number)
    val names = handles.map(Handle::name)
    return when (val first = targets.firstOrNull() ?: return null) {
        is Target.Along -> when (val mover = first.movers.singleOrNull() ?: return null) {
            is Mover.Part -> SnappedHandle(mover.part, HandleOwner.Part, names)
            is Mover.Element -> SnappedHandle(active, HandleOwner.Element(mover.element), names)
            is Mover.Volume -> SnappedHandle(active, HandleOwner.Feature(mover.feature), names)
            // A face's own place pulled along its normal is held along the model's axes that normal runs along.
            is Mover.Face -> {
                val held = if (names == listOf(HandleName.DISTANCE)) axesAlong(first.direction) else names
                SnappedHandle(active, HandleOwner.Face(mover.face, mover.body), held)
            }
        }
        is Target.FaceMove -> part.faceMoving(first.face, first.body, ::mayChange)?.let {
            SnappedHandle(active, HandleOwner.Feature(it), listOf(HandleName.DISTANCE))
        }
        else -> feature?.let { SnappedHandle(active, HandleOwner.Feature(it), names) }
    }
}

/**
 * Whether a link holding [handle] to a place of part [part] that reads [reads] would read what reads what the handle
 * moves: a cycle in the dependency graph (report 315), which a link would chase. A part's own place moves all
 * of it, and every part whose place is held to it.
 */
private fun Session.wouldCycle(handle: SnappedHandle, part: PartId, reads: Set<FeatureId>): Boolean {
    // A part's place held to another part whose place reads it, through the links holding part places, is a cycle too.
    if (handle.of == HandleOwner.Part && part != handle.part) return handle.part in document.partPlaceReads(part)
    if (reads.isEmpty()) return false
    if (part != handle.part) return false
    val holding = document.partsById[part] ?: return true
    val links = document.linkReads(part)
    // A place made by what cuts or adds to what the handle moves would have to come first: what moves would no longer be
    // cut by it, a link silently taking a volume out of a cut (smoke-model, 2026-11-18).
    if (actsOnWhatMoves(handle, reads)) return true
    return when (val owner = handle.of) {
        is HandleOwner.Feature -> holding.linkWouldCycle(owner.feature, reads, links)
        is HandleOwner.Element -> owned(handle).any { holding.linkWouldCycle(it, reads, links) }
        is HandleOwner.Face -> owned(handle).any { holding.linkWouldCycle(it, reads, links) }
        HandleOwner.Part -> true
    }
}

/**
 * Whether any of [reads], or anything the part's order puts before one of them, acts on a volume made by what [handle]
 * moves, as a cut through it does: the link would put what moves after it, out of its reach (smoke-model, 2026-11-18:
 * block's top held to a face made after the hole that cut it failed).
 */
private fun Session.actsOnWhatMoves(handle: SnappedHandle, reads: Set<FeatureId>): Boolean {
    val own = owned(handle)
    return own.isNotEmpty() && before(reads).any { reader -> evaluation.targetsOf(reader)?.targets.orEmpty().any { it.creator in own } }
}

/** [reads] and every feature of the part being edited that the order it goes in needs before any of them. */
private fun Session.before(reads: Set<FeatureId>): Set<FeatureId> {
    val orders = HashMap<ElementId?, ScopeOrder>()
    fun orderOf(scope: ElementId?) = orders.getOrPut(scope) { evaluation.orders[scope] ?: part.orderOf(scope, evaluation) }
    fun needs(step: OrderStep): Set<OrderStep> = when (step) {
        is OrderStep.Apply -> part.featureOrNull(step.feature)?.let { orderOf(it.element).needs[step] }
        is OrderStep.Include -> part.elementsById[step.element]?.let { orderOf(it.parent).needs[step] }
    }.orEmpty()
    // A feature within an element is reached in the scopes around by the element that holds it.
    val start = reads.flatMap { read ->
        val element = part.featureOrNull(read)?.element
        listOf(OrderStep.Apply(read)) + listOfNotNull(element).plus(element?.let(part::ancestors).orEmpty()).map(OrderStep::Include)
    }
    val seen = start.toHashSet()
    val pending = ArrayDeque(start)
    while (pending.isNotEmpty()) needs(pending.removeLast()).filter(seen::add).forEach(pending::addLast)
    return seen.flatMapTo(HashSet()) { step ->
        when (step) {
            is OrderStep.Apply -> listOf(step.feature)
            is OrderStep.Include -> part.within(step.element).let { inside -> part.features.filter { it.element in inside }.map { it.id } }
        }
    }
}

/** The features of the part being edited whose numbers or place [handle] sets. */
private fun Session.owned(handle: SnappedHandle): Set<FeatureId> = when (val owner = handle.of) {
    is HandleOwner.Feature -> setOf(owner.feature)
    is HandleOwner.Element -> {
        val inside = part.within(owner.element)
        part.features.filter { it.element in inside }.map { it.id }.toSet()
    }
    // A face's place is what made the face's, or the extension or cut of it that holds it.
    is HandleOwner.Face -> featuresIn(owner.face).toSet() + listOfNotNull(locationHolder(owner.face, owner.body)?.id)
    HandleOwner.Part -> emptySet()
}

/**
 * The lasting name of [target] among the parts' bodies, the part being edited first, but those [bodyRefused] says the
 * snap moves, and a place [refused] says a link to would be a cycle; null where none names it, or the name does not
 * find it again where it is.
 */
private fun Session.anchorOf(target: SnapTarget, bodyRefused: (PartId, BodyId) -> Boolean, refused: (PartId, Anchor) -> Boolean): Anchor? {
    val parts = listOf(active) + document.parts.map { it.id }.filter { it != active }
    return parts.firstNotNullOfOrNull { part ->
        val bodies = resultOf(part).evaluation.bodies
        val near = bodies.filterKeys { !bodyRefused(part, it) }
        anchorIn(part, near.laidOutView(), target)?.takeIf { anchor ->
            !refused(part, anchor) && anchor.point(bodies.laidOutView())?.let { (it - target.point).length <= NEAR } == true
        }
    }
}

private fun anchorIn(part: PartId, bodies: Map<BodyId, Body>, target: SnapTarget): Anchor? = when (target.on) {
    Snapped.VERTEX -> bodies.keys.firstNotNullOfOrNull { cornerAt(part, it, target.point, bodies) }
    // An edge's middle is the point half along it.
    Snapped.EDGE, Snapped.MIDPOINT -> bodies.keys.firstNotNullOfOrNull { edgePointAt(part, it, target.point, NEAR, bodies) }
    // A round edge's centre lasts as that, following the round (regression case 630); a flat face's middle as its point.
    Snapped.CENTRE -> bodies.keys.firstNotNullOfOrNull { centreAt(part, it, target.point, bodies) } ?: pointOnFace(part, bodies, target)
    Snapped.FACE -> pointOnFace(part, bodies, target)
    Snapped.PLANE -> target.plane?.let { planePointAt(part, SketchPlane.valueOf(it.name), target.point) }
}

/** The point of a face of [bodies] [target] is on, the face it lies nearest of those holding it. */
private fun pointOnFace(part: PartId, bodies: Map<BodyId, Body>, target: SnapTarget): Anchor.OnFace? = bodies.flatMap { (id, body) ->
    body.faces.map {
        id to
            it
    }
}
    .filter { (_, face) ->
        abs(face.surface.signedDistance(target.point)) <= NEAR &&
            face.locate(target.point, Tolerance.DEFAULT) != Containment.OUTSIDE
    }
    .minByOrNull { (_, face) -> abs(face.surface.signedDistance(target.point)) }
    ?.let { (id, face) -> facePointAt(part, id, face, target.point, bodies) }

// How near, in millimetres, a place on the model is to where it is drawn: a curve's or a curved face's drawing lies
// within twice the mesh's chord tolerance of it.
private const val NEAR = Session.CHORD_TOLERANCE * 2

/** The location names of the model's axes [direction] runs along: those it has any part along. */
private fun axesAlong(direction: Vec3): List<String> = listOf(direction.x, direction.y, direction.z).withIndex()
    .filter { abs(it.value) > Tolerance.DEFAULT.angular }
    .map { HandleName.LOCATION[it.index] }
