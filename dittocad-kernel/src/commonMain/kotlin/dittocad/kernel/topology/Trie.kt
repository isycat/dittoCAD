package dittocad.kernel.topology

import kotlin.concurrent.Volatile

/**
 * A map that is never changed, only made again with a key put or taken away, sharing all but the path to that key
 * with the map it came from: a hash array mapped trie. A body made from another by changing a few faces makes its
 * lookups this way at the cost of the faces changed, not of the whole body. It can only be looked up in, never walked:
 * its keys hash by identity, so any order it held would change from run to run.
 */
internal class Trie<K : Any, V : Any> private constructor(private val root: Node, val size: Int) {
    operator fun get(key: K): V? = findEntry(key, key.hashCode())?.let(::valueOf)

    private fun findEntry(key: Any, hash: Int): Entry? {
        var node: Node = root
        var shift = 0
        var found: Entry? = null
        while (node is Branch) {
            val bit = bitOf(hash, shift)
            if (node.bitmap and bit == 0) break
            val slot = node.slots[node.indexOf(bit)]
            if (slot is Branch) {
                node = slot
                shift += BITS
            } else if (slot is Entry) {
                if (slot.key == key) found = slot
                break
            } else {
                node = slot as Node
            }
        }
        return found ?: (node as? Collision)?.entries?.firstOrNull { it.key == key }
    }

    /** This map with [key] at [value]. */
    fun put(key: K, value: V): Trie<K, V> {
        TrieWork.entries++
        val hash = key.hashCode()
        val existing = findEntry(key, hash)
        if (existing != null && existing.value === value) return this
        val made = put(root, Entry(key, value, hash), 0)
        return if (made === root) this else Trie(made, if (existing == null) size + 1 else size)
    }

    /** This map without [key]. */
    fun remove(key: K): Trie<K, V> {
        TrieWork.entries++
        val made = remove(root, key, key.hashCode(), 0) ?: return EMPTY_TRIE.cast()
        return if (made === root) this else Trie(made, size - 1)
    }

    private fun valueOf(entry: Entry): V = entry.value as V

    private sealed interface Node

    private class Entry(val key: Any, val value: Any, val hash: Int)

    private class Branch(val bitmap: Int, val slots: Array<Any>) : Node {
        fun indexOf(bit: Int): Int = (bitmap and (bit - 1)).countOneBits()
    }

    private class Collision(val hash: Int, val entries: List<Entry>) : Node

    private fun put(node: Node, entry: Entry, shift: Int): Node = when (node) {
        is Collision -> {
            val at = node.entries.indexOfFirst { it.key == entry.key }
            if (at < 0) {
                made(Collision(node.hash, node.entries + entry))
            } else if (node.entries[at].value === entry.value) {
                node
            } else {
                made(Collision(node.hash, node.entries.toMutableList().also { it[at] = entry }))
            }
        }

        is Branch -> {
            val bit = bitOf(entry.hash, shift)
            val index = node.indexOf(bit)
            if (node.bitmap and bit == 0) {
                made(Branch(node.bitmap or bit, node.slots.inserted(index, entry)))
            } else {
                val slot = node.slots[index]
                val replaced = putInto(slot, entry, shift)
                if (replaced === slot) node else made(Branch(node.bitmap, node.slots.copyOf().also { it[index] = replaced }))
            }
        }
    }

    // What a branch's [slot] becomes with [entry] put in it.
    private fun putInto(slot: Any, entry: Entry, shift: Int): Any = when (slot) {
        is Node -> put(slot, entry, shift + BITS)
        is Entry if slot.key == entry.key -> if (slot.value === entry.value) slot else entry
        is Entry -> joined(slot, entry, shift + BITS)
        else -> error("a trie's slot is an entry or a node")
    }

    // Two entries whose hashes agree up to [shift]: a branch for each step their hashes still agree, or a collision.
    private fun joined(a: Entry, b: Entry, shift: Int): Node {
        if (a.hash == b.hash) return made(Collision(a.hash, listOf(a, b)))
        val bitA = bitOf(a.hash, shift)
        val bitB = bitOf(b.hash, shift)
        return if (bitA == bitB) {
            made(Branch(bitA, arrayOf(joined(a, b, shift + BITS))))
        } else {
            made(Branch(bitA or bitB, if (bitA.toUInt() < bitB.toUInt()) arrayOf(a, b) else arrayOf(b, a)))
        }
    }

    // [node] without [key]: the same node where it holds no such key, null where nothing is left of it.
    private fun remove(node: Node, key: Any, hash: Int, shift: Int): Node? = when (node) {
        is Collision -> {
            val left = node.entries.filter { it.key != key }
            when {
                left.size == node.entries.size -> node
                left.size == 1 -> made(Branch(bitOf(hash, shift), arrayOf(left.single())))
                else -> made(Collision(node.hash, left))
            }
        }

        is Branch -> {
            val bit = bitOf(hash, shift)
            if (node.bitmap and bit == 0) node else removeFrom(node, key, hash, shift)
        }
    }

    // [node] without [key], which the slot its hash chooses holds or leads to.
    private fun removeFrom(node: Branch, key: Any, hash: Int, shift: Int): Node? {
        val bit = bitOf(hash, shift)
        val index = node.indexOf(bit)
        return when (val slot = node.slots[index]) {
            is Entry -> if (slot.key != key) node else without(node, bit, index)
            is Node -> when (val left = remove(slot, key, hash, shift + BITS)) {
                slot -> node
                null -> without(node, bit, index)
                // A branch left holding one entry alone gives the entry up to its parent.
                else -> made(Branch(node.bitmap, node.slots.copyOf().also { it[index] = (left as? Branch)?.single() ?: left }))
            }

            else -> error("a trie's slot is an entry or a node")
        }
    }

    private fun Branch.single(): Any = slots.singleOrNull()?.takeIf { it is Entry } ?: this

    private fun without(node: Branch, bit: Int, index: Int): Node? =
        if (node.bitmap == bit) null else made(Branch(node.bitmap and bit.inv(), node.slots.removed(index)))

    private fun <T : Node> made(node: T): T = node.also { TrieWork.nodes++ }

    private fun Array<Any>.inserted(index: Int, slot: Any): Array<Any> = arrayOfNulls<Any>(size + 1).also { copy ->
        copyInto(copy, 0, 0, index)
        copy[index] = slot
        copyInto(copy, index + 1, index, size)
    } as Array<Any>

    private fun Array<Any>.removed(index: Int): Array<Any> = arrayOfNulls<Any>(size - 1).also { copy ->
        copyInto(copy, 0, 0, index)
        copyInto(copy, index, index + 1, size)
    } as Array<Any>

    private fun bitOf(hash: Int, shift: Int): Int = 1 shl ((hash ushr shift) and MASK)

    private fun <A : Any, B : Any> cast(): Trie<A, B> = this as Trie<A, B>

    companion object {
        // A branch's bitmap is one Int, a bit for each of its slots: as many bits of a hash as choose one of them.
        private val BITS = Int.SIZE_BITS.countTrailingZeroBits()
        private val MASK = Int.SIZE_BITS - 1

        private val EMPTY_TRIE: Trie<Any, Any> = Trie(Branch(0, emptyArray()), 0)

        fun <K : Any, V : Any> empty(): Trie<K, V> = EMPTY_TRIE as Trie<K, V>
    }
}

/** The entries put into or taken from tries, and the trie nodes made for them: work, counted and never timed. */
internal object TrieWork {
    @Volatile
    var entries = 0L

    @Volatile
    var nodes = 0L
}
