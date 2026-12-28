package dittocad.model.evaluation

import dittocad.model.document.PartId

// A compressed binary trie of the two document places, high bits first. An edit shares every untouched branch.
internal class PartPairs private constructor(private val root: Node?) : AbstractList<Pair<PartId, PartId>>() {
    private sealed class Node(val key: Long, val count: Int)

    private class Entry(key: Long, val pair: Pair<PartId, PartId>) : Node(key, 1)

    private class Fork(val low: Node, val high: Node) : Node(low.key, low.count + high.count) {
        val bit = (low.key xor high.key).takeHighestOneBit()
    }

    override val size: Int get() = root?.count ?: 0

    override fun get(index: Int): Pair<PartId, PartId> {
        if (index !in indices) throw IndexOutOfBoundsException("pair $index of $size")
        return at(checkNotNull(root), index)
    }

    private tailrec fun at(node: Node, index: Int): Pair<PartId, PartId> = when (node) {
        is Entry -> node.pair
        is Fork -> if (index < node.low.count) at(node.low, index) else at(node.high, index - node.low.count)
    }

    override fun iterator(): Iterator<Pair<PartId, PartId>> = iterator {
        val pending = ArrayDeque<Node>()
        root?.let(pending::addLast)
        while (pending.isNotEmpty()) {
            when (val node = pending.removeLast()) {
                is Entry -> yield(node.pair)
                is Fork -> {
                    pending.addLast(node.high)
                    pending.addLast(node.low)
                }
            }
        }
    }

    private fun Node.add(entry: Entry): Node {
        val difference = (key xor entry.key).takeHighestOneBit()
        return when {
            difference == 0L -> this
            this !is Fork || difference > bit -> if (key < entry.key) Fork(this, entry) else Fork(entry, this)
            entry.key and bit == 0L -> Fork(low.add(entry), high)
            else -> Fork(low, high.add(entry))
        }
    }

    private fun Node.remove(place: Long): Node? = when (this) {
        is Entry -> takeUnless { key == place }
        is Fork -> if (place and bit == 0L) {
            low.remove(place)?.let { Fork(it, high) } ?: high
        } else {
            high.remove(place)?.let { Fork(low, it) } ?: low
        }
    }

    fun edited(removed: Set<Long>, added: Map<Long, Pair<PartId, PartId>>): PartPairs {
        if (removed.isEmpty() && added.isEmpty()) return this
        val left = removed.fold(root) { tree, key -> tree?.remove(key) }
        val updated = added.entries.fold(left) { tree, (key, pair) ->
            val entry = Entry(key, pair)
            tree?.add(entry) ?: entry
        }
        return PartPairs(updated)
    }

    companion object {
        fun key(first: Int, second: Int): Long = (first.toLong() shl Int.SIZE_BITS) or second.toLong()

        fun of(order: Map<PartId, Int>, partners: Map<PartId, Set<PartId>>): PartPairs {
            val entries = partners.flatMap { (a, others) ->
                val first = order.getValue(a)
                others.mapNotNull { b -> order.getValue(b).takeIf { it > first }?.let { Entry(key(first, it), a to b) } }
            }.sortedBy { it.key }
            return PartPairs(if (entries.isEmpty()) null else tree(entries, 0, entries.size))
        }

        // Split at the highest differing bit, allocating only the forks of the final tree.
        private fun tree(entries: List<Entry>, from: Int, end: Int): Node {
            if (from + 1 == end) return entries[from]
            val bit = (entries[from].key xor entries[end - 1].key).takeHighestOneBit()
            var low = from
            var high = end - 1
            while (low + 1 < high) {
                val middle = (low + high).ushr(1)
                if (entries[middle].key and bit == 0L) low = middle else high = middle
            }
            return Fork(tree(entries, from, high), tree(entries, high, end))
        }
    }
}
