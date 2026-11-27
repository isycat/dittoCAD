package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace

/**
 * Each part's box where a document places it, round its volumes as made, kept from one document to the next: a part
 * is boxed again only where it was placed otherwise or made anew since, its box put in the kept space ([PartSpace]) and
 * its old one passed over. What a drag looks up near the part dragged ([SnapScope], [Collider]) is found down that
 * space, so a drag begins for the cost of what changed since the last, never by boxing every part.
 */
class PlacedPartBoxes private constructor(private val read: Read, private val entries: Map<PartId, Entry>, private val space: PartSpace) {
    /**
     * What the boxes were found for: the document's parts and their places among them, its places, and what the parts
     * were made as. A later document's edits of these say which parts changed ([changedIn]).
     */
    private class Read(document: Document, val made: Map<PartId, *>?) {
        val parts: List<Part> = document.parts
        val partsById: Map<PartId, Part> = document.partsById
        val partPlaces: Map<PartId, Int> = document.partPlaces
        val places: List<PartPlace> = document.places
        val placesByPart: Map<PartId, PartPlace> = document.placesByPart

        /** Whether [document] and [made] are those read, the very same. */
        fun isOf(document: Document, made: Map<PartId, *>): Boolean =
            sameParts(document) && document.places === places && document.placesByPart === placesByPart && made === this.made

        /** Whether [document] has the parts read, in their order. */
        fun sameParts(document: Document): Boolean = document.parts === parts || document.partPlaces === partPlaces
    }

    /** A part's volumes, [bodies], made as [made], placed by [at], and [box], the box round each of them placed, together. */
    class Entry internal constructor(val made: Any, val at: Transform, val bodies: Collection<Body>, val box: Aabb) {
        /** Whether this is the part made as [made], standing at [at]. */
        internal fun standsAs(made: Any, at: Transform) = this.made === made && this.at == at
    }

    /** [part]'s volumes and box; null where it has no volume. */
    operator fun get(part: PartId): Entry? = entries[part]

    private val live = { part: PartId, version: Any -> entries[part] === version }

    /**
     * Each part whose box comes within [reach] of [box], handed to [found] with its volumes: the kept boxes that meet it are
     * read, never every part's. Returns how many boxes met it, stale ones counted: work, counted.
     */
    fun overlapping(box: Aabb, reach: Double, found: (PartId, Entry) -> Unit): Int =
        space.overlapping(box, live, reach) { found(it, entries.getValue(it)) }

    /** How many parts were boxed to find these, and how many were looked at: work, counted. */
    var partsBoxed: Int = 0
        private set
    var partsLookedAt: Int = 0
        private set

    /**
     * The parts placed otherwise, made anew, added or taken away in [document], made as [madeNow] says, since these boxes
     * were found; null where that is not known, when any may be.
     */
    private fun changedIn(document: Document, madeNow: Map<PartId, *>?): Set<PartId>? {
        val parts = if (read.sameParts(document)) emptySet() else document.partsById.changedFrom(read.partsById) ?: return null
        val moved = if (document.places === read.places) emptySet() else document.placesByPart.changedFrom(read.placesByPart) ?: return null
        val remade = madeNow?.let { now -> read.made?.let { now.changedFrom(it) } } ?: return null
        return parts + moved + remade
    }

    /** These boxes with [changed]'s found again in [document]: only theirs are boxed and put in the kept space. */
    private fun again(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        madeOf: (PartId) -> Any,
        madeNow: Map<PartId, *>,
        changed: Set<PartId>,
    ): PlacedPartBoxes {
        val changes = changesOf(document, bodiesOf, madeOf, changed)
        if (changes.isEmpty() && read.isOf(document, madeNow)) return this
        val kept = if (changes.isEmpty()) entries else entries.edited(changes)
        val added = changes.mapNotNull { (id, entry) -> entry?.let { PartSpace.Entry(id, it, it.box) } }
        val space = space.with(added, kept.size) { part, version -> kept[part] === version }
        return PlacedPartBoxes(Read(document, madeNow), kept, space).also {
            it.partsBoxed = added.size
            it.partsLookedAt = changed.size
        }
    }

    // The entries of [changed] as [document] places them now, each null where the part has no volume; those standing as
    // they were left out.
    private fun changesOf(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        madeOf: (PartId) -> Any,
        changed: Set<PartId>,
    ): Map<PartId, Entry?> {
        val changes = HashMap<PartId, Entry?>()
        for (id in changed) {
            val now = if (id in document.partsById) madeOf(id) else null
            val at = Joining.placementOf(document, id)
            if (now == null || entries[id]?.standsAs(now, at) != true) changes[id] = now?.let { boxed(it, at, bodiesOf(id)) }
        }
        return changes
    }

    companion object {
        /**
         * [document]'s parts' boxes where it places them, each part made as [madeOf] says with the volumes [bodiesOf]
         * gives it; where [before] was found for an earlier document and the parts' evaluations come from [made], an
         * edit ([EditedMap]) of the map [before]'s came from, only the parts placed otherwise or made anew since are
         * boxed, the rest carried on ([again]).
         */
        fun of(
            document: Document,
            bodiesOf: (PartId) -> Collection<Body>,
            madeOf: (PartId) -> Any = bodiesOf,
            made: Map<PartId, *>? = null,
            before: PlacedPartBoxes? = null,
        ): PlacedPartBoxes {
            if (before != null &&
                made != null
            ) {
                before.changedIn(document, made)?.let { return before.again(document, bodiesOf, madeOf, made, it) }
            }
            val entries = HashMap<PartId, Entry>(document.parts.size * 2)
            var boxed = 0
            for (part in document.parts) {
                val now = madeOf(part.id)
                val at = Joining.placementOf(document, part.id)
                val was = before?.entries?.get(part.id)
                val entry = if (was != null && was.made === now &&
                    was.at == at
                ) {
                    was
                } else {
                    boxed(now, at, bodiesOf(part.id))?.also { boxed++ }
                }
                entry?.let { entries[part.id] = it }
            }
            val space = PartSpace.of(entries.map { (id, entry) -> PartSpace.Entry(id, entry, entry.box) })
            return PlacedPartBoxes(Read(document, made), entries, space)
                .also {
                    it.partsBoxed = boxed
                    it.partsLookedAt = document.parts.size
                }
        }

        // [bodies] made as [made] placed by [at], with the box round them there; null where there is none.
        private fun boxed(made: Any, at: Transform, bodies: Collection<Body>): Entry? = bodies.takeIf { it.isNotEmpty() }?.let {
            Entry(made, at, it, it.map { body -> Interference.placedBox(body.bounds, at) }.reduce(Aabb::union))
        }
    }
}
