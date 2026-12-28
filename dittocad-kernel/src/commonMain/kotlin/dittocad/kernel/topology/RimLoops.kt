package dittocad.kernel.topology

import dittocad.kernel.geometry.AtRest
import dittocad.kernel.geometry.Forgettable
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import kotlin.concurrent.Volatile

internal object RimWork {
    @Volatile
    var loopsRead = 0L
}

// A plane's bounds are its edges' bounds. Only the path to a replaced loop changes.
private sealed class Boundary {
    abstract val size: Int
    abstract val count: Int
    abstract val bounds: Aabb
    abstract val box: Aabb
    abstract val most: Double

    class Single(val loop: Loop, strays: Map<Edge, Double>) : Boundary() {
        override val size = 1
        override val count = loop.coedges.size
        override val bounds = loop.coedges.map { it.edge.bounds }.reduce(Aabb::union)
        override val box = loop.coedges.map { it.edge.box }.reduce(Aabb::union)
        override val most = loop.coedges.maxOf { maxOf(strays.getValue(it.edge), it.edge.endGap) }
    }

    class Pairing(val left: Boundary, val right: Boundary) : Boundary() {
        override val size = left.size + right.size
        override val count = left.count + right.count
        override val bounds = left.bounds.union(right.bounds)
        override val box = left.box.union(right.box)
        override val most = maxOf(left.most, right.most)
    }

    fun replacing(at: Int, loop: Single): Boundary = when (this) {
        is Single -> loop
        is Pairing -> if (at < left.size) {
            Pairing(left.replacing(at, loop), right)
        } else {
            Pairing(left, right.replacing(at - left.size, loop))
        }
    }

    fun loop(at: Int): Loop = when (this) {
        is Single -> loop
        is Pairing -> if (at < left.size) left.loop(at) else right.loop(at - left.size)
    }

    fun edge(at: Int): Edge = when (this) {
        is Single -> loop.coedges[at].edge
        is Pairing -> if (at < left.count) left.edge(at) else right.edge(at - left.count)
    }

    companion object {
        fun of(face: Face, from: Int, until: Int): Boundary {
            if (until == from + 1) return Single(face.loops[from], face.strays)
            val split = from + (until - from) / 2
            return Pairing(of(face, from, split), of(face, split, until))
        }
    }
}

private class RimLoops(private val tree: Boundary) : AbstractList<Loop>() {
    override val size get() = tree.size

    override fun get(index: Int): Loop {
        if (index !in indices) throw IndexOutOfBoundsException("loop $index of $size")
        RimWork.loopsRead++
        return tree.loop(index)
    }
}

private class RimEdges(private val tree: Boundary) : AbstractList<Edge>() {
    override val size get() = tree.count

    override fun get(index: Int): Edge {
        if (index !in indices) throw IndexOutOfBoundsException("edge $index of $size")
        return tree.edge(index)
    }
}

internal class RimIndex private constructor(
    private val face: Face,
    private val tree: Boundary,
    private val slots: Trie<Edge, Int>,
    val strays: TrieMap<Edge, Double>,
) : Forgettable {
    val edges: List<Edge> = RimEdges(tree)
    val most: Double get() = tree.most

    override val inUse: Boolean get() = face.uses > 0

    override fun forget() {
        if (face.rimIndex === this) face.rimIndex = null
    }

    fun replaced(old: Edge, replacement: Edge): Pair<Face, Int>? {
        val at = slots[old] ?: return null
        if (slots[replacement] != null) return null
        val use = tree.loop(at).coedges.singleOrNull() ?: return null
        RimWork.loopsRead++
        val loop = Loop(listOf(Coedge(replacement, use.forward)))
        val distance = straysOf(Face(face.surface, face.forward, listOf(loop), face.name))
        val rim = Boundary.Single(loop, distance)
        if (rim.most > Tolerance.DEFAULT.linear) return null
        val next = tree.replacing(at, rim)
        val made = Face(face.surface, face.forward, RimLoops(next), face.name, face.origins)
        made.boundedAs(next.bounds)
        made.boxKept = next.box
        val changed = slots.remove(old).put(replacement, at)
        val kept = strays.trie.remove(old).put(replacement, distance.getValue(replacement))
        retain(made, next, changed, kept)
        return made to at
    }

    companion object {
        fun of(face: Face): RimIndex? {
            var slots = Trie.empty<Edge, Int>()
            var strays = Trie.empty<Edge, Double>()
            face.loops.forEachIndexed { at, loop ->
                RimWork.loopsRead++
                if (loop.coedges.isEmpty()) return null
                loop.coedges.forEach { use ->
                    slots = slots.put(use.edge, at)
                    strays = strays.put(use.edge, face.strays.getValue(use.edge))
                }
            }
            val tree = Boundary.of(face, 0, face.loops.size)
            if (slots.size != tree.count || tree.most > Tolerance.DEFAULT.linear) return null
            return retain(face, tree, slots, strays)
        }

        private fun retain(face: Face, tree: Boundary, slots: Trie<Edge, Int>, strays: Trie<Edge, Double>): RimIndex =
            RimIndex(face, tree, slots, TrieMap(strays) { face.edges }).also {
                face.rimIndex = it
                AtRest.list(it)
            }
    }
}

internal fun Face.withRim(old: Edge, replacement: Edge): Pair<Face, Int>? {
    if (surface !is Plane || loops.isEmpty()) return null
    if (!old.isClosed || !replacement.isClosed) return null
    return (rimIndex ?: RimIndex.of(this))?.replaced(old, replacement)
}
