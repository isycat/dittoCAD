package dittocad.kernel.topology

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
import dittocad.kernel.math.anyOverlapping
import dittocad.kernel.math.anyWhere

/**
 * Things of a body (faces or edges) in box trees, each tree made once and never changed: a body made from another by
 * changing a few faces shares that one's trees and adds one of its own things made. Trees are joined, the things in
 * them still in the body made anew, when a newer one holds at least as many as the one before it, so the trees number
 * a logarithm of the things and each thing is put in a tree anew as often. A thing no longer in the body may stay in an
 * older tree: whatever asks tells which are ([present]).
 */
internal class BoxLevels<T : Any> private constructor(private val levels: List<Level<T>>, private val anew: Boolean) {
    private class Level<T>(val things: List<T>, val tree: BoxTree)

    /** Whether one tree holds them all, each still in the body: made anew, or every tree joined, those gone left out. */
    val whole: Boolean get() = anew

    fun anyMeeting(box: Aabb, margin: Double, present: (T) -> Boolean): Boolean = levels.any { level ->
        level.tree.anyOverlapping(box, margin) { index -> present(level.things[index]) }
    }

    fun anyWhere(near: (Aabb) -> Boolean, present: (T) -> Boolean): Boolean = levels.any { level ->
        level.tree.anyWhere(near) { index -> present(level.things[index]) }
    }

    fun <U : Any> overlapping(other: BoxLevels<U>, margin: Double, into: Transform?, room: BoxTree.Room, found: (T, U) -> Boolean) {
        for (mine in levels) {
            for (theirs in other.levels) {
                var stop = false
                mine.tree.overlapping(theirs.tree, margin, into, room) { a, b ->
                    found(mine.things[a], theirs.things[b]).also { if (it) stop = true }
                }
                if (stop) return
            }
        }
    }

    /** The things meeting [box] within [margin] that [present] says are in the body, each once, in no order. */
    fun meeting(box: Aabb, margin: Double, present: (T) -> Boolean): List<T> {
        if (levels.size == 1 && anew) {
            val level = levels[0]
            val hits = level.tree.overlapping(box, margin)
            if (hits.isEmpty()) return emptyList()
            val out = ArrayList<T>(hits.size)
            for (idx in hits) {
                val item = level.things[idx]
                if (present(item)) out += item
            }
            return out
        }
        val out = LinkedHashSet<T>()
        for (level in levels) {
            for (idx in level.tree.overlapping(box, margin)) {
                val item = level.things[idx]
                if (present(item)) out += item
            }
        }
        return out.toList()
    }

    /** The things whose boxes [near] holds for, as [BoxTree.where] asks it, that [present] says are in the body, each once, in no order. */
    fun where(near: (Aabb) -> Boolean, present: (T) -> Boolean): List<T> {
        if (levels.size == 1 && anew) {
            val level = levels[0]
            val hits = level.tree.where(near)
            if (hits.isEmpty()) return emptyList()
            val out = ArrayList<T>(hits.size)
            for (idx in hits) {
                val item = level.things[idx]
                if (present(item)) out += item
            }
            return out
        }
        val out = LinkedHashSet<T>()
        for (level in levels) {
            for (idx in level.tree.where(near)) {
                val item = level.things[idx]
                if (present(item)) out += item
            }
        }
        return out.toList()
    }

    /** These levels with [added] put in a tree of their own, trees joined as their sizes say, their things those [present]. */
    fun carried(added: List<T>, boxOf: (T) -> Aabb, present: (T) -> Boolean): BoxLevels<T> {
        // Faces taken away and none made leave the trees as they were, those gone still in them.
        if (added.isEmpty()) return BoxLevels(levels, anew = false)
        val joined = ArrayList(levels)
        var top = added
        while (joined.isNotEmpty() && top.size >= joined.last().things.size) {
            top = joined.removeAt(joined.lastIndex).things.filter(present) + top
        }
        joined += level(top, boxOf)
        return BoxLevels(joined, anew = joined.size == 1)
    }

    companion object {
        fun <T : Any> of(things: List<T>, boxOf: (T) -> Aabb): BoxLevels<T> {
            val items = if (things is RunFaces) ArrayList(things) else things
            return BoxLevels(if (items.isEmpty()) emptyList() else listOf(level(items, boxOf)), anew = true)
        }

        private fun <T : Any> level(things: List<T>, boxOf: (T) -> Aabb): Level<T> = Level(things, BoxTree(things.map(boxOf)))
    }
}

/** Whether [face] is one of this body's: looked up. */
internal fun Body.holds(face: Face): Boolean = ranksHeld.value.ranks[face] != null

/** Whether [edge] is one of this body's: looked up. */
internal fun Body.holds(edge: Edge): Boolean = facesOf[edge] != null

// A carried tree can still hold faces removed by a cut.
internal fun Body.anyFaceMeeting(box: Aabb, margin: Double, accept: (Face) -> Boolean = { true }): Boolean =
    faceLevelsHeld.value.anyMeeting(box, margin) { holds(it) && accept(it) }

internal fun Body.anyFaceWhere(near: (Aabb) -> Boolean, accept: (Face) -> Boolean = { true }): Boolean =
    faceLevelsHeld.value.anyWhere(near) { holds(it) && accept(it) }

/** The faces whose [box] meets [box] within [margin], in the body's order: found in the trees, never by walking the faces. */
internal fun Body.facesMeeting(box: Aabb, margin: Double): List<Face> =
    faceLevelsHeld.value.meeting(box, margin) { holds(it) }.sortedWith(inBodyOrder)

/**
 * The faces whose [box] [edge] comes within [margin] of ([Edge.reaching]), in the body's order: a node of the trees the
 * edge passes clear of is not gone into, so a long edge is asked only about the faces along it.
 */
internal fun Body.facesReached(edge: Edge, margin: Double): List<Face> = if (!edge.curve.halvedInBoxes) {
    facesMeeting(edge.box, margin)
} else {
    edge.reaching(margin).let { reaches -> faceLevelsHeld.value.where(reaches) { holds(it) }.sortedWith(inBodyOrder) }
}

/** The edges whose [box] meets [box] within [margin], in the body's order of edges. */
internal fun Body.edgesMeeting(box: Aabb, margin: Double): List<Edge> =
    edgeLevelsHeld.value.meeting(box, margin) { holds(it) }.sortedWith(inEdgeOrder)

/** The edges whose boxes [near] holds for, as [BoxTree.where] asks it, in the body's order of edges. */
internal fun Body.edgesWhere(near: (Aabb) -> Boolean): List<Edge> = edgeLevelsHeld.value.where(near) { holds(it) }.sortedWith(inEdgeOrder)
