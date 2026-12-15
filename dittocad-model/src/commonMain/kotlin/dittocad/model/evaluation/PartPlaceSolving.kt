package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.numbers.Notation

/**
 * The places of parts the links made by snapping a part's place put them at, solved where the document's parts are
 * placed, before their joints: each part changed, with its place in the document, and every link [held], changed or
 * already holding. The window follows only the part places not held.
 */
class PartsPlaced(
    val places: Map<PartId, Transform>,
    val held: Set<SnapLink>,
    /** The links solved, as found for the document: for the next solve of a document with the same ones to read. */
    val links: PartLinks? = null,
) {
    /** [document] with each part standing where these put it; [document] itself where they changed none. */
    fun placedIn(document: Document): Document = if (places.isEmpty()) document else Joining.placing(document, places)

    companion object {
        val NONE = PartsPlaced(emptyMap(), emptySet())
    }
}

/**
 * The links of [document] that hold a part's place to a place on another part, by the part they hold, and the parts
 * each part's place is read by: found once for the document's links, however many solves read them.
 */
class PartLinks(document: Document) {
    /** Each part's links holding its place, of the parts the document has. */
    val byPart: Map<PartId, List<SnapLink>> = document.snapLinks
        .filter { it.handle.of == HandleOwner.Part && it.to.part != it.handle.part }
        .groupBy { it.handle.part }
        .filterKeys { it in document.partsById }

    private val readers: Map<PartId, List<PartId>> =
        byPart.entries.flatMap { (part, links) -> links.map { it.to.part to part } }.groupBy({ it.first }, { it.second })

    /** The document's links these were found from: they are another document's where it holds these same ones. */
    val of: List<SnapLink> = document.snapLinks

    /** The parts whose places links hold among [changed], and those whose links read one of those, in turn. */
    fun reaching(changed: Set<PartId>): MutableSet<PartId> {
        val reached = changed.filterTo(LinkedHashSet()) { it in byPart }
        val asked = ArrayDeque(changed)
        val seen = LinkedHashSet(changed)
        while (asked.isNotEmpty()) {
            for (reader in readers[asked.removeFirst()].orEmpty()) {
                if (seen.add(reader)) asked += reader
                reached += reader
            }
        }
        return reached
    }
}

/**
 * Solves the links that hold a part's place to a place on another part: the part is moved along its own axes, each named
 * arrow bringing its origin, or the point the link holds, to the place, written as the window's drag of that arrow writes
 * it. A part is placed after the parts its links read, in the document's coordinates; parts whose links read each other,
 * a link to a part's own model, and one whose place is not there are left to the window, which follows them.
 */
object PartPlaceSolving {
    /**
     * [document]'s parts as the links holding their places put them, each part's bodies as [bodiesOf] gives them in its own
     * coordinates, an offset read with the values [parametersOf] gives the part the link holds, each coordinate written by
     * [writes].
     */
    fun solved(
        document: Document,
        bodiesOf: (PartId) -> Map<BodyId, Body>,
        parametersOf: (PartId) -> Map<String, Quantity>,
        writes: Notation,
        links: PartLinks = PartLinks(document),
        again: Pair<PartsPlaced, Set<PartId>>? = null,
    ): PartsPlaced {
        val byPart = links.byPart
        if (byPart.isEmpty()) return PartsPlaced(emptyMap(), emptySet(), links)
        val places = LinkedHashMap<PartId, Transform>()
        val held = LinkedHashSet<SnapLink>()
        fun placeOf(part: PartId) = places[part] ?: Joining.placementOf(document, part)
        // Where [document] is one these links were solved in, [again]'s, with only some parts made or placed otherwise
        // since: the parts their links read from those, in turn, alone placed again; every other stands where it was
        // solved to, and its links hold as they did (PERF-60).
        val pending = again?.let { (before, changed) ->
            links.reaching(changed).also { solving -> before.held.filterTo(held) { it.handle.part !in solving } }
        } ?: byPart.keys.toMutableSet()
        // A part waits for every part its links read whose place links hold too.
        val rounds = generateSequence { pending.filter { part -> byPart.getValue(part).none { it.to.part in pending } }.ifEmpty { null } }
        rounds.flatten().forEach { part ->
            pending -= part
            val was = placeOf(part)
            linksSolved += byPart.getValue(part).size
            val now = byPart.getValue(part).fold(was) { at, link ->
                link.placing(at, placeOf(link.to.part), bodiesOf(link.to.part), parametersOf(part), writes)?.also { held += link } ?: at
            }
            if (now != was) places[part] = now
        }
        return PartsPlaced(places, held, links)
    }

    /**
     * [place], a part's, with each arrow this link names bringing the point it holds to the link's place on the part
     * placed at [anchor] with [bodies], standing the link's offset off it; null where the place is not there, or a name is
     * not an arrow of the part's place.
     */
    private fun SnapLink.placing(
        place: Transform,
        anchor: Transform,
        bodies: Map<BodyId, Body>,
        parameters: Map<String, Quantity>,
        writes: Notation,
    ): Transform? {
        val axes = handle.names.map { name -> HandleNames.LOCATION.indexOf(name).takeIf { it >= 0 } ?: return null }
        val (at, off) = reached(bodies, parameters) ?: return null
        // A point held other than the origin stands where it does from it, in the part's own axes as it is turned now.
        val from = handle.from.takeIf { it.size == AXES.size }?.let { (x, y, z) -> place.direction(Vec3(x, y, z)) } ?: Vec3.ZERO
        val directions = axes.map { place.direction(AXES[it]).normalized() }
        // Its origin carried along each arrow as the arrow's drag carries it, each number written as the drag writes it.
        val origin = reaching(place.translation, directions, anchor.point(at) - from, off, writes) ?: return null
        return Transform.translation(origin - place.translation) after place
    }

    private val AXES = listOf(Vec3.X, Vec3.Y, Vec3.Z)

    /** How many links holding parts' places have been solved: work, counted and never timed. */
    var linksSolved = 0L
        private set
}

/**
 * The parts whose places [part]'s place reads through the links holding part places, and those theirs read in turn: a
 * link holding the place of one of them to a place on [part] would be a cycle (report 315), each part waiting for the
 * other, so it is refused as it is made.
 */
fun Document.partPlaceReads(part: PartId): Set<PartId> {
    val reads = snapLinks.filter { it.handle.of == HandleOwner.Part && it.to.part != it.handle.part }
        .groupBy({ it.handle.part }, { it.to.part })
    val seen = LinkedHashSet<PartId>()
    val pending = ArrayDeque(reads[part].orEmpty())
    while (pending.isNotEmpty()) {
        val next = pending.removeFirst()
        if (seen.add(next)) pending.addAll(reads[next].orEmpty())
    }
    return seen
}
