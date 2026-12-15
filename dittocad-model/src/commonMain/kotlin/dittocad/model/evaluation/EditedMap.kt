package dittocad.model.evaluation

/**
 * A map that is another, [base], with a few of its keys given other values, taken away or added: what an edit makes of
 * a map with an entry for each part of a document, for the cost of the entries it changed, never copied whole (change
 * isolation). It is in every way the [LinkedHashMap] that would be [base] with those changes made to it: what it holds,
 * and the order it goes through it in. A key given another value keeps its place; one added, or taken away and put
 * again, comes last.
 *
 * Edited again ([edited]), it keeps the same base and gathers the changes, till they are many beside the base: then the
 * map is made whole again, once for as many changes as the base had entries, so an edit costs what it changed however
 * often the map is edited. It says which keys the edit that made it changed ([changedSince]).
 */
class EditedMap<K, V : Any> private constructor(
    private val base: Map<K, V>,
    // The keys whose values are not the base's: null where the key was taken away. In the order they first changed.
    private val changes: Map<K, V?>,
    // Keys of the base taken away and put again, which come after it among those added.
    private val moved: Set<K>,
    override val size: Int,
    // Which map this one was edited from, by that map's [token], never the map itself, which would hold every map before
    // it; and the keys that edit changed.
    private val from: Any?,
    private val changed: Set<K>,
) : AbstractMap<K, V>() {
    /**
     * The keys whose values the edit that made this changed, taken away or added since [earlier]; null where [earlier] is
     * not the map that edit was made of, when any key may have changed.
     */
    fun changedSince(earlier: Map<K, *>?): Set<K>? =
        changed.takeIf { from != null && ((earlier as? EditedMap<*, *>)?.token ?: earlier) === from }

    /**
     * The keys whose values are not the very ones [earlier] holds, added or taken away included, where [earlier] is one
     * of the maps edited from the same base as this one, or that base: found from the changes both gathered, never from
     * the base, so the work is what was edited since the base, however many edits apart the two are; null where that is
     * not known, when any key may differ.
     */
    fun changedFrom(earlier: Map<K, *>): Set<K>? {
        if (earlier === this) return emptySet()
        changedSince(earlier)?.let { return it }
        val others = when {
            earlier === base -> emptyMap<K, Any?>()
            earlier is EditedMap<K, *> && earlier.base === base -> earlier.changes
            else -> return null
        }
        return (changes.keys + others.keys).filterTo(LinkedHashSet()) { key ->
            this[key] !== earlier[key] || containsKey(key) != earlier.containsKey(key)
        }
    }

    // What stands for this map in those edited from it: a map not edited yet stands for itself, the base it holds.
    private val token: Any = if (from == null && changes.isEmpty()) base else Any()

    /**
     * This map with each key of [changes] given its value there, or taken away where that is null: the keys it names
     * alone are worked on, and [changedSince] this one names them.
     */
    fun edited(changes: Map<K, V?>): EditedMap<K, V> {
        if (changes.isEmpty()) return EditedMap(base, this.changes, moved, size, token, emptySet())
        val gathered = LinkedHashMap(this.changes)
        val moved = LinkedHashSet(moved)
        var size = size
        for ((key, value) in changes) {
            val had = containsKey(key)
            size += (if (value != null) 1 else 0) - (if (had) 1 else 0)
            gather(gathered, moved, key, value, had)
        }
        val keys = changes.keys.toSet()
        return if (gathered.size * WHOLE_AGAIN <= base.size + FEW) {
            EditedMap(base, gathered, moved, size, token, keys)
        } else {
            EditedMap(whole(gathered, moved, size), emptyMap(), emptySet(), size, token, keys)
        }
    }

    // Puts into [gathered] and [moved] the change of [key] to [value], where it [had] a value before.
    private fun gather(gathered: MutableMap<K, V?>, moved: MutableSet<K>, key: K, value: V?, had: Boolean) {
        val inBase = base.containsKey(key)
        when {
            value == null && !inBase -> gathered.remove(key)
            value == null -> {
                gathered[key] = null
                moved -= key
            }
            had -> gathered[key] = value
            // Put again after it was taken away, or added: it comes last.
            else -> {
                gathered.remove(key)
                gathered[key] = value
                if (inBase) moved += key
            }
        }
        // A key the base holds put back as it was there, in its place, is the base's again.
        if (value != null && key !in moved && base[key] === value) gathered.remove(key)
    }

    // The base with [gathered] and [moved] made in it, whole: [size] entries, in the order the map goes through them.
    private fun whole(gathered: Map<K, V?>, moved: Set<K>, size: Int): Map<K, V> {
        val whole = LinkedHashMap<K, V>(size * 2)
        for ((key, value) in base) {
            if (key in moved) continue
            val now = if (gathered.containsKey(key)) gathered[key] else value
            if (now != null) whole[key] = now
        }
        for ((key, value) in gathered) if (value != null && (key in moved || !base.containsKey(key))) whole[key] = value
        return whole
    }

    override fun containsKey(key: K): Boolean = if (changes.containsKey(key)) changes[key] != null else base.containsKey(key)

    override fun get(key: K): V? = if (changes.containsKey(key)) changes[key] else base[key]

    override fun isEmpty(): Boolean = size == 0

    override val entries: Set<Map.Entry<K, V>> = object : AbstractSet<Map.Entry<K, V>>() {
        override val size: Int get() = this@EditedMap.size

        override fun iterator(): Iterator<Map.Entry<K, V>> = if (changes.isEmpty()) base.entries.iterator() else Changed()
    }

    // The base's entries in their order, those changed as they are now and those taken away left out, then those added.
    private inner class Changed : Iterator<Map.Entry<K, V>> {
        private val kept = base.entries.iterator()
        private val came = changes.entries.iterator()
        private var next: Map.Entry<K, V>? = null

        private fun find(): Map.Entry<K, V>? {
            while (next == null && kept.hasNext()) {
                val entry = kept.next()
                next = when {
                    !changes.containsKey(entry.key) -> entry
                    entry.key in moved -> null
                    else -> changes[entry.key]?.let { Entry(entry.key, it) }
                }
            }
            while (next == null && came.hasNext()) {
                val (key, value) = came.next()
                if (value != null && (key in moved || !base.containsKey(key))) next = Entry(key, value)
            }
            return next
        }

        override fun hasNext(): Boolean = find() != null

        override fun next(): Map.Entry<K, V> = (find() ?: throw NoSuchElementException()).also { next = null }
    }

    private class Entry<K, V>(override val key: K, override val value: V) : Map.Entry<K, V> {
        override fun equals(other: Any?): Boolean = other is Map.Entry<*, *> && other.key == key && other.value == value

        override fun hashCode(): Int = key.hashCode() xor value.hashCode()

        override fun toString(): String = "$key=$value"
    }

    companion object {
        /** [map] as an edited map that has not been edited yet: [map] is held, never copied, and must never change. */
        fun <K, V : Any> of(map: Map<K, V>): EditedMap<K, V> =
            map as? EditedMap<K, V> ?: EditedMap(map, emptyMap(), emptySet(), map.size, null, emptySet())

        // The map is made whole again once its changes are more than an eighth of its base, and a few.
        private const val WHOLE_AGAIN = 8
        private const val FEW = 16
    }
}

/** [this] with [changes] made to it ([EditedMap.edited]): held, never copied, where it is not an edited map already. */
fun <K, V : Any> Map<K, V>.edited(changes: Map<K, V?>): EditedMap<K, V> = EditedMap.of(this).edited(changes)

/** The keys whose values in [this] are not the very ones [earlier] holds ([EditedMap.changedFrom]); null where that is not known. */
fun <K> Map<K, *>.changedFrom(earlier: Map<K, *>): Set<K>? = when {
    this === earlier -> emptySet()
    this is EditedMap<K, *> -> changedFrom(earlier)
    else -> null
}
