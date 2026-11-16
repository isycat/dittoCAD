package dittocad.ui

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.document.unlinkingSnap
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.linkReads
import dittocad.model.evaluation.linkWouldCycle
import dittocad.model.evaluation.planePointAt
import dittocad.model.evaluation.point
import dittocad.model.evaluation.reads
import kotlin.math.abs

/** The answers "Create link?" takes: Always and Never also set how later snaps link. */
enum class LinkAnswer(val marked: String) {
    ALWAYS("&Always"),
    YES("&Yes"),
    NO("&No"),
    NEVER("Ne&ver"),
    ;

    /** The answer as it reads, without the mark before its letter. */
    val label: String get() = marked.replace("&", "")
}

/** What a snap brought a handle to: [point], on what [on] says, and for a principal plane, which [plane]. */
class SnapTarget(val point: Vec3, val on: Snapped, val plane: OriginPlane? = null)

/**
 * After a snap brought [handles], of [feature] or, null, of an element or a part, to [target]: links them to it as the
 * settings say, asking, making the link at once, or not. Nothing is offered where the place snapped to cannot be named
 * so it lasts, or is on what the handles move, which a link would chase.
 */
fun Session.offerLink(feature: FeatureId?, handles: List<Handle>, target: SnapTarget) {
    val linking = snapLinkChoice.linking
    if (linking == SnapLinking.NEVER) return
    val handle = snappedHandleOf(feature, handles) ?: return
    // A volume the handle makes moves with it; a place on a face it only trims or cuts is still the face's maker's.
    val anchor = anchorOf(target, { part, body -> wouldCycle(handle, part, setOf(body.creator)) }) { part, anchor ->
        wouldCycle(handle, part, anchor.reads() - owned(handle))
    } ?: return
    val link = SnapLink(handle, anchor)
    if (linking == SnapLinking.ALWAYS) amended = document.linkingSnap(link) else linkOffer = link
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
    if (answer == LinkAnswer.ALWAYS || answer == LinkAnswer.YES) amended = document.linkingSnap(link)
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
 * [next] without the links made by snapping it overrides: those of whose numbers it writes any otherwise than it is now.
 * Whatever sets a number a link holds, a drag, a typed value, a parameter or a script, lets the link go, and the number
 * stays as it was set.
 */
internal fun Session.releasing(next: Document): Document {
    val kept = next.snapLinks.filter { link -> link !in document.snapLinks || holds(link, next) }
    return if (kept.size == next.snapLinks.size) next else next.copy(snapLinks = kept)
}

// Whether [next] leaves the numbers [link] holds as they are: each written as a follow writes it, which leaves the
// document as it is, leaves [next] as it is too.
private fun Session.holds(link: SnapLink, next: Document): Boolean {
    val feature = (link.handle.of as? HandleOwner.Feature)?.feature
    return handlesOf(this, link.handle.part, link.handle.of).filter { it.name in link.handle.names }
        .flatMap { it.drag(it.length) { length -> Units.shown.length(length) }.orEmpty() }
        .all { change ->
            val now = listOf(change)
            dragged(document, feature, now) != document || dragged(next, feature, now) == next
        }
}

private fun Session.following(document: Document, link: SnapLink): Document? {
    val all = handlesOf(this, link.handle.part, link.handle.of)
    val handles = link.handle.names.mapNotNull { name -> all.firstOrNull { it.name == name } }
    val point = link.to.point(resultOf(link.to.part).evaluation.bodies)
    val changes = point?.takeIf { handles.size == link.handle.names.size }?.let { place ->
        handles.map { handle ->
            handle.lengthReaching(place).takeIf {
                handle.free || it > 0.0
            }?.let { handle.drag(it) { length -> Units.shown.length(length) } }
        }
    }?.takeIf { null !in it }?.flatMap { it.orEmpty() }
    return changes?.let { dragged(document, (link.handle.of as? HandleOwner.Feature)?.feature, it) }
}

private fun Session.ownerThere(link: SnapLink): Boolean {
    val part = document.parts.firstOrNull { it.id == link.handle.part } ?: return false
    return when (val owner = link.handle.of) {
        is HandleOwner.Feature -> part.features.any { it.id == owner.feature }
        is HandleOwner.Element -> part.elements.any { it.id == owner.element }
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
        is Target.PartOrigin -> SnappedHandle(first.part, HandleOwner.Part, names)
        is Target.ElementOrigin -> SnappedHandle(active, HandleOwner.Element(first.element), names)
        is Target.FaceMove -> part.faceMoving(first.face, first.body)?.let {
            SnappedHandle(active, HandleOwner.Feature(it), listOf(HandleName.DISTANCE))
        }
        else -> feature?.let { SnappedHandle(active, HandleOwner.Feature(it), names) }
    }
}

/**
 * Whether a link holding [handle] to a place of part [part] that reads [reads] would read what reads what the handle
 * moves: a cycle in the dependency graph (owner, report 315), which a link would chase. A part's own place moves all
 * of it.
 */
private fun Session.wouldCycle(handle: SnappedHandle, part: PartId, reads: Set<FeatureId>): Boolean {
    if (reads.isEmpty()) return false
    if (part != handle.part) return false
    val holding = document.parts.firstOrNull { it.id == part } ?: return true
    val links = document.linkReads(part)
    return when (val owner = handle.of) {
        is HandleOwner.Feature -> holding.linkWouldCycle(owner.feature, reads, links)
        is HandleOwner.Element -> owned(handle).any { holding.linkWouldCycle(it, reads, links) }
        HandleOwner.Part -> true
    }
}

/** The features of the part being edited whose numbers or place [handle] sets. */
private fun Session.owned(handle: SnappedHandle): Set<FeatureId> = when (val owner = handle.of) {
    is HandleOwner.Feature -> setOf(owner.feature)
    is HandleOwner.Element -> {
        val inside = part.within(owner.element)
        part.features.filter { it.element in inside }.map { it.id }.toSet()
    }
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
        anchorIn(part, near, target)?.takeIf { anchor ->
            !refused(part, anchor) && anchor.point(bodies)?.let { (it - target.point).length <= NEAR } == true
        }
    }
}

private fun anchorIn(part: PartId, bodies: Map<BodyId, Body>, target: SnapTarget): Anchor? = when (target.on) {
    Snapped.VERTEX -> bodies.keys.firstNotNullOfOrNull { cornerAt(part, it, target.point, bodies) }
    // An edge's middle is the point half along it; a centre lasts as the point of the face it lies on, where one has it.
    Snapped.EDGE, Snapped.MIDPOINT -> bodies.keys.firstNotNullOfOrNull { edgePointAt(part, it, target.point, NEAR, bodies) }
    Snapped.FACE, Snapped.CENTRE -> bodies.flatMap { (id, body) -> body.faces.map { id to it } }
        .filter { (_, face) ->
            abs(face.surface.signedDistance(target.point)) <= NEAR &&
                face.locate(target.point, Tolerance.DEFAULT) != Containment.OUTSIDE
        }
        .minByOrNull { (_, face) -> abs(face.surface.signedDistance(target.point)) }
        ?.let { (id, face) -> facePointAt(part, id, face, target.point, bodies) }
    Snapped.PLANE -> target.plane?.let { planePointAt(part, SketchPlane.valueOf(it.name), target.point) }
}

/** [link]'s place, in the part's own words. */
fun Session.describe(link: SnapLink): String {
    fun bodyOf(body: BodyId) = part.featureOrNull(body.creator)?.let { bodyName(this, body.value) } ?: "a volume not there now"
    return when (val to = link.to) {
        // Named by the sides they lie between, as a person says them: "the edge between the top and front faces of block".
        is Anchor.Corner -> sidesOf(to.faces).takeIf {
            it.size > 1
        }?.let { "the vertex at the ${spoken(it)} of ${bodyOf(to.faces.first().body)}" }
            ?: "a vertex of ${bodyOf(to.faces.first().body)}"
        is Anchor.OnEdge -> sidesOf(to.faces).takeIf { it.size == 2 }
            ?.let { "the edge between the ${spoken(it)} faces of ${bodyOf(to.faces.first().body)}" }
            ?: "an edge of ${bodyOf(to.faces.first().body)}"
        is Anchor.OnFace -> describe(to.face)
        is Anchor.OnPlane -> "the ${to.plane.name} plane"
    }
}

// How near, in millimetres, a place on the model is to where it is drawn: a curve's or a curved face's drawing lies
// within twice the mesh's chord tolerance of it.
private const val NEAR = Session.CHORD_TOLERANCE * 2
