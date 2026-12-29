package dittocad.model.evaluation

import dittocad.model.document.PartId

// A compressed binary trie of the two document places, high bits first. An edit shares every untouched branch.
class PartPairs<T : Any> private constructor(private val root: Node<T>?) : AbstractList<T>() {
    private sealed class Node<T>(val key: Long, val count: Int)

    private class Entry<T>(key: Long, val value: T) : Node<T>(key, 1)

    private class Fork<T>(val low: Node<T>, val high: Node<T>) : Node<T>(low.key, low.count + high.count) {
        val bit = (low.key xor high.key).takeHighestOneBit()
    }

    override val size: Int get() = root?.count ?: 0

    override fun get(index: Int): T {
        if (index !in indices) throw IndexOutOfBoundsException("pair $index of $size")
        return at(checkNotNull(root), index)
    }

    private tailrec fun at(node: Node<T>, index: Int): T = when (node) {
        is Entry -> node.value
        is Fork -> if (index < node.low.count) at(node.low, index) else at(node.high, index - node.low.count)
    }

    override fun iterator(): Iterator<T> = iterator {
        val pending = ArrayDeque<Node<T>>()
        root?.let(pending::addLast)
        while (pending.isNotEmpty()) {
            when (val node = pending.removeLast()) {
                is Entry -> yield(node.value)
                is Fork -> {
                    pending.addLast(node.high)
                    pending.addLast(node.low)
                }
            }
        }
    }

    private fun Node<T>.add(entry: Entry<T>): Node<T> {
        val difference = (key xor entry.key).takeHighestOneBit()
        return when {
            difference == 0L && this is Entry -> entry
            this !is Fork || difference > bit -> if (key < entry.key) Fork(this, entry) else Fork(entry, this)
            entry.key and bit == 0L -> Fork(low.add(entry), high)
            else -> Fork(low, high.add(entry))
        }
    }

    private fun Node<T>.remove(place: Long): Node<T>? = when (this) {
        is Entry -> takeUnless { key == place }
        is Fork -> if (place and bit == 0L) {
            low.remove(place)?.let { Fork(it, high) } ?: high
        } else {
            high.remove(place)?.let { Fork(low, it) } ?: low
        }
    }

    /** Two versions have the same keys and values if the branches they do not share agree. */
    fun sameEntriesAs(other: PartPairs<T>): Boolean = same(root, other.root)

    private fun same(a: Node<T>?, b: Node<T>?): Boolean = when {
        a === b -> true
        a == null || b == null || a.key != b.key || a.count != b.count -> false
        a is Entry && b is Entry -> a.value == b.value
        a is Fork && b is Fork -> same(a.low, b.low) && same(a.high, b.high)
        else -> false
    }

    fun valueAt(key: Long): T? = root?.find(key)

    private tailrec fun Node<T>.find(place: Long): T? = when (this) {
        is Entry -> value.takeIf { key == place }
        is Fork -> if (place and bit == 0L) low.find(place) else high.find(place)
    }

    /** Replace one entry, or drop it for a null value, sharing all unrelated branches. */
    fun with(key: Long, value: T?): PartPairs<T> {
        if (value == null) return if (valueAt(key) == null) this else PartPairs(root?.remove(key))
        val entry = Entry(key, value)
        return PartPairs(root?.add(entry) ?: entry)
    }

    internal fun edited(removed: Set<Long>, added: Map<Long, T>): PartPairs<T> {
        if (removed.isEmpty() && added.isEmpty()) return this
        val left = removed.fold(root) { tree, key -> tree?.remove(key) }
        val updated = added.entries.fold(left) { tree, (key, pair) ->
            val entry = Entry(key, pair)
            tree?.add(entry) ?: entry
        }
        return PartPairs(updated)
    }

    companion object {
        fun <T : Any> empty(): PartPairs<T> = PartPairs(null)

        internal fun key(first: Int, second: Int): Long = (first.toLong() shl Int.SIZE_BITS) or second.toLong()

        internal fun of(order: Map<PartId, Int>, partners: Map<PartId, Set<PartId>>): PartPairs<Pair<PartId, PartId>> {
            val entries = partners.flatMap { (a, others) ->
                val first = order.getValue(a)
                others.mapNotNull { b -> order.getValue(b).takeIf { it > first }?.let { Entry(key(first, it), a to b) } }
            }.sortedBy { it.key }
            return PartPairs(if (entries.isEmpty()) null else tree(entries, 0, entries.size))
        }

        // Split at the highest differing bit, allocating only the forks of the final tree.
        private fun <T> tree(entries: List<Entry<T>>, from: Int, end: Int): Node<T> {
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
