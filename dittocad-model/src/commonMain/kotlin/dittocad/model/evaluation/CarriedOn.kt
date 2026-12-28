package dittocad.model.evaluation

/**
 * A map that begins as [base], which it never changes, and keeps every change made to it apart: so what a part's
 * evaluation recorded up to one of its steps is carried into the next evaluation for the cost of what that one changes,
 * never copied whole (change isolation). It is in every way the [LinkedHashMap] that would be [base] with the same
 * changes made to it: what it holds, and the order it goes through it in. A key put again keeps its place; one taken
 * away and put again comes last.
 */
internal class CarriedMap<K, V : Any>(internal val base: Map<K, V>) : AbstractMutableMap<K, V>() {
    // Keys of the base given another value, each in its place.
    private val replaced = LinkedHashMap<K, V>()

    // Keys of the base taken away; one put again after is in [added].
    private val gone = LinkedHashSet<K>()

    // Keys the base does not hold, or holds but took away first, in the order they came.
    private val added = LinkedHashMap<K, V>()

    private fun inBase(key: K) = key !in gone && base.containsKey(key)

    /** Whether it changed [base] only by adding after it: every entry of the base in it, as it was and in its place. */
    internal val onlyAdded: Boolean get() = replaced.isEmpty() && gone.isEmpty()

    /** Whether it took none of [base]'s keys away: every entry of the base in it, in its place, if not as it was. */
    internal val noneGone: Boolean get() = gone.isEmpty()

    /** The keys of [base] it gave another value, each still in its place. */
    internal val replacedKeys: Set<K> get() = replaced.keys

    /** What was added after [base], in order, read through. */
    internal val after: Map<K, V> get() = added

    /** Every key it gave another value than [base] has, took away or added. */
    internal fun changedKeys(): Set<K> = LinkedHashSet<K>().also { into ->
        into += replaced.keys
        into += gone
        into += added.keys
    }

    /** Makes in [target] every change it made to [base]: what it took away taken away, what it put put. */
    internal fun replayOnto(target: MutableMap<K, V>) {
        gone.forEach { if (it !in added) target.remove(it) }
        target.putAll(replaced)
        target.putAll(added)
    }

    override val size: Int get() = base.size - gone.size + added.size

    override fun isEmpty(): Boolean = size == 0

    override fun containsKey(key: K): Boolean = added.containsKey(key) || inBase(key)

    override fun get(key: K): V? = added[key] ?: if (key in gone) null else replaced[key] ?: base[key]

    override fun put(key: K, value: V): V? = when {
        added.containsKey(key) -> added.put(key, value)
        inBase(key) -> replaced.put(key, value) ?: base[key]
        else -> added.put(key, value)
    }

    override fun remove(key: K): V? = when {
        added.containsKey(key) -> added.remove(key)
        inBase(key) -> {
            gone += key
            replaced.remove(key) ?: base[key]
        }
        else -> null
    }

    override fun clear() {
        gone += base.keys
        replaced.clear()
        added.clear()
    }

    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> = object : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
        override val size: Int get() = this@CarriedMap.size

        override fun add(element: MutableMap.MutableEntry<K, V>): Boolean =
            throw UnsupportedOperationException("a carried map's entries are read only")

        override fun iterator(): MutableIterator<MutableMap.MutableEntry<K, V>> = object : MutableIterator<MutableMap.MutableEntry<K, V>> {
            private val kept = base.entries.iterator()
            private val came = added.entries.iterator()
            private var next: Map.Entry<K, V>? = null

            // An entry of the base or of what was added is handed out as it is, never copied: only one given another
            // value is made anew.
            private fun find(): Map.Entry<K, V>? {
                while (next == null && kept.hasNext()) {
                    val entry = kept.next()
                    val key = entry.key
                    if (key in gone) continue
                    next = replaced[key]?.let { Entry(key, it) } ?: entry
                }
                if (next == null && came.hasNext()) next = came.next()
                return next
            }

            override fun hasNext(): Boolean = find() != null

            override fun next(): MutableMap.MutableEntry<K, V> {
                val entry = find() ?: throw NoSuchElementException()
                next = null
                // Handed out as an entry of a map to read: what is handed out is never set through it.
                @Suppress("UNCHECKED_CAST")
                return entry as? MutableMap.MutableEntry<K, V> ?: Entry(entry.key, entry.value)
            }

            override fun remove() = throw UnsupportedOperationException("a carried map's entries are read only")
        }
    }

    private class Entry<K, V>(override val key: K, override val value: V) : MutableMap.MutableEntry<K, V> {
        override fun setValue(newValue: V): V = throw UnsupportedOperationException("a carried map's entries are read only")

        override fun equals(other: Any?): Boolean = other is Map.Entry<*, *> && other.key == key && other.value == value

        override fun hashCode(): Int = key.hashCode() xor value.hashCode()

        override fun toString(): String = "$key=$value"
    }
}

/** A list that begins as [base], which it never changes, and keeps what is added to it apart ([CarriedMap]). */
internal class CarriedList<T>(private val base: List<T>) : AbstractMutableList<T>() {
    private val added = ArrayList<T>()

    /** How many items were added after [base]. */
    internal val addedCount: Int get() = added.size

    override val size: Int get() = base.size + added.size

    override fun get(index: Int): T = if (index < base.size) base[index] else added[index - base.size]

    override fun add(index: Int, element: T) {
        if (index != size) throw UnsupportedOperationException("a carried list is only added to at its end")
        added += element
    }

    override fun removeAt(index: Int): T = throw UnsupportedOperationException("a carried list is only added to")

    override fun set(index: Int, element: T): T = throw UnsupportedOperationException("a carried list is only added to")
}

/** A set that begins as [base], which it never changes, and keeps what is added to it apart ([CarriedMap]). */
internal class CarriedSet<T>(private val base: Set<T>) : AbstractMutableSet<T>() {
    private val added = LinkedHashSet<T>()

    /** Adds to [target] what was added to [base]. */
    internal fun addedInto(target: MutableSet<T>) {
        target += added
    }

    override val size: Int get() = base.size + added.size

    override fun contains(element: T): Boolean = element in base || element in added

    override fun add(element: T): Boolean = element !in base && added.add(element)

    override fun iterator(): MutableIterator<T> = object : MutableIterator<T> {
        private val kept = base.iterator()
        private val came = added.iterator()

        override fun hasNext(): Boolean = kept.hasNext() || came.hasNext()

        override fun next(): T = if (kept.hasNext()) kept.next() else came.next()

        override fun remove() = throw UnsupportedOperationException("a carried set is only added to")
    }
}

/**
 * A map an evaluation works out with an entry for each of many things, as one for each feature of a part, carried to
 * the next evaluation, which changes only the entries an edit changed ([changing]): what it hands out begins as the
 * map last worked out whole, with every change made since, and is worked out whole again only once those changes are a
 * share of it. So an edit of one entry costs what that entry does, however many there are.
 */
internal class Carrying<K, V : Any> {
    private var base: Map<K, V> = emptyMap()

    // What changed since [base] was worked out: a value, or null where the entry went.
    private val since = LinkedHashMap<K, V?>()

    private var last: Map<K, V> = emptyMap()

    /** [whole], worked out whole: what changes are carried on from. */
    fun whole(whole: Map<K, V>): Map<K, V> {
        base = whole
        since.clear()
        last = whole
        return whole
    }

    /** The map as handed out last, with [key]'s entry [value], or none where that is null. */
    fun changing(key: K, value: V?): Map<K, V> {
        if (last[key] == value) return last
        since[key] = value
        val changed = CarriedMap(base)
        since.forEach { (key, value) -> if (value == null) changed.remove(key) else changed[key] = value }
        if (since.size > base.size / SHARE + SPARE) return whole(LinkedHashMap(changed))
        last = changed
        return changed
    }

    /** The map as handed out last, nothing changed. */
    fun unchanged(): Map<K, V> = last

    private companion object {
        const val SHARE = 4
        const val SPARE = 8
    }
}

/**
 * What a map handed out by an evaluation shares with one handed out before it ([leadSharedWith]): its first [count]
 * entries are those of that one, in the same order, the very same but for those of the keys [replaced], given another
 * value in their place; and [after] holds those after them, in order.
 */
class Lead<K, V>(val count: Int, val after: Map<K, V>, val replaced: Set<K> = emptySet())

/**
 * What this map, handed out by an evaluation, shares with [earlier], handed out before it, found for what changed
 * between them and never by going through either: where both carry on from one map ([CarriedMap]), or this from
 * [earlier] itself, and neither took away any of its keys, only adding after it or giving a key another value in its
 * place. So what was made of the entries they share is carried on, and only those replaced and those after them are
 * gone through. Null where that is not so.
 */
fun <K, V : Any> Map<K, V>.leadSharedWith(earlier: Map<K, V>): Lead<K, V>? {
    if (this === earlier) return Lead(size, emptyMap())
    val now = this as? CarriedMap<K, V> ?: return null
    if (!now.noneGone) return null
    val replaced = LinkedHashSet<K>()

    // A key given again the very value it had, as each an element made is as the element is taken in, holds what it held.
    fun differing(keys: Set<K>) = keys.filterTo(replaced) { this[it] !== earlier[it] }
    differing(now.replacedKeys)
    if (now.base !== earlier) {
        if (earlier !is CarriedMap<*, *> || earlier.base !== now.base || !earlier.noneGone) return null
        @Suppress("UNCHECKED_CAST")
        differing((earlier as CarriedMap<K, V>).replacedKeys)
    }
    return Lead(now.base.size, now.after, replaced)
}

/**
 * Each entry this map, handed out by an evaluation, holds otherwise than [earlier], handed out before it: [changed] is
 * told what [earlier] held there and what this holds, either null where none is. Where both carry on from one map
 * ([CarriedMap]), each through the maps carried on from each other, only the keys those changed are gone through;
 * otherwise both are, entry by entry, as when the evaluation worked the map out whole.
 */
fun <K, V : Any> Map<K, V>.eachChangedSince(earlier: Map<K, V>, changed: (was: V?, now: V?) -> Unit) {
    if (this === earlier) return
    val keys = changedKeysSince(earlier)
    if (keys != null) {
        for (key in keys) {
            val was = earlier[key]
            val now = this[key]
            if (was !== now) changed(was, now)
        }
        return
    }
    for ((key, was) in earlier) {
        val now = this[key]
        if (now !== was) changed(was, now)
    }
    for ((key, now) in this) if (!earlier.containsKey(key)) changed(null, now)
}

// The keys this and [earlier] may differ at, where both carry on from one map: those each map on the way changed. Null
// where they share no such map.
internal fun <K, V : Any> Map<K, V>.changedKeysSince(earlier: Map<K, V>): Set<K>? {
    if (this === earlier || (isEmpty() && earlier.isEmpty())) return emptySet()
    val mine = carriedChain()
    val theirs = earlier.carriedChain()
    val common = mine.firstOrNull { map -> theirs.any { it === map } } ?: return null
    val keys = LinkedHashSet<K>()
    for (chain in listOf(mine, theirs)) {
        for (map in chain) {
            if (map === common) break
            keys += (map as CarriedMap<K, V>).changedKeys()
        }
    }
    return keys
}

// This map and those it carries on from, nearest first, down to one worked out whole.
private fun <K, V : Any> Map<K, V>.carriedChain(): List<Map<K, V>> {
    val chain = ArrayList<Map<K, V>>()
    var at: Map<K, V>? = this
    while (at != null) {
        chain += at
        at = (at as? CarriedMap<K, V>)?.base
    }
    return chain
}
