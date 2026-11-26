package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.model.document.PartId

/**
 * Parts' boxes where they stand, kept across edits so a part made anew or moved is put in, and its old box passed
 * over, for the cost of what changed: never built again over every part. Held as a few box trees of falling sizes,
 * each never changed once made (so a space edited from this one shares them, and this one stays as it was): the boxes
 * an edit puts in make a tree of their own, merged with the trees no larger than it, so a box is in one tree at a time
 * and goes through as many merges as the number of parts doubles, the cost a box once put in pays. A box a later edit
 * moved or took away stays in its tree, stale, until a merge leaves it out; [live] tells which are, by the version of
 * the part each was put in for.
 */
internal class PartSpace private constructor(private val trees: List<Tree>, private val entries: Int) {
    /** One tree: the parts, the version each was put in for, and their boxes, the tree over those. */
    private class Tree(val parts: List<PartId>, val versions: List<Any>, val boxes: List<Aabb>) {
        val index = BoxTree(boxes)
        val size: Int get() = parts.size
    }

    /** A part's box, as put in for its [version]. */
    class Entry(val part: PartId, val version: Any, val box: Aabb)

    /**
     * Each part whose box comes within [margin] of [box], as [live] says it stands now, handed to [found]: the trees'
     * boxes that meet it are read, stale ones passed over. Returns how many boxes met it, stale ones counted: work, counted.
     */
    fun overlapping(box: Aabb, live: (PartId, Any) -> Boolean, margin: Double = 0.0, found: (PartId) -> Unit): Int {
        var met = 0
        for (tree in trees) {
            for (at in tree.index.overlapping(box, margin)) {
                met++
                if (live(tree.parts[at], tree.versions[at])) found(tree.parts[at])
            }
        }
        return met
    }

    /**
     * This space with [added] put in, the parts [live] still says stand, [standing] of them: the new boxes and every
     * tree no larger than them merged into one, stale boxes left out. Where stale boxes would come to outnumber the
     * parts standing, every tree is merged into one: rebuilding then costs what putting in those boxes paid.
     */
    fun with(added: List<Entry>, standing: Int, live: (PartId, Any) -> Boolean): PartSpace {
        if (added.isEmpty()) return this
        val total = entries + added.size
        if (total > standing * 2) return of(trees.flatMap { it.entriesLive(live) } + added)
        val kept = ArrayList<Tree>()
        val merged = ArrayList(added)
        var dropped = 0
        // The trees run from the largest to the smallest: those no larger than what is merged join it.
        for (tree in trees.asReversed()) {
            if (tree.size <= merged.size) {
                val live = tree.entriesLive(live)
                dropped += tree.size - live.size
                merged += live
            } else {
                kept += tree
            }
        }
        kept.reverse()
        kept += make(merged)
        kept.sortByDescending { it.size }
        return PartSpace(kept, total - dropped)
    }

    private fun Tree.entriesLive(live: (PartId, Any) -> Boolean): List<Entry> =
        parts.indices.filter { live(parts[it], versions[it]) }.map { Entry(parts[it], versions[it], boxes[it]) }

    companion object {
        /** A space of [entries], each part's box for its version, in one tree. */
        fun of(entries: List<Entry>): PartSpace = PartSpace(if (entries.isEmpty()) emptyList() else listOf(make(entries)), entries.size)

        private fun make(entries: List<Entry>): Tree = Tree(entries.map { it.part }, entries.map { it.version }, entries.map { it.box })
    }
}
