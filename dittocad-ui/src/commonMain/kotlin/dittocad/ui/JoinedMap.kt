package dittocad.ui

/**
 * [lead]'s entries, then [tail]'s that [lead] does not hold, read through and never copied: what was found of the
 * volumes an edit left as they were, carried on, with what was found of the rest.
 */
internal class JoinedMap<K, V>(private val lead: Map<K, V>, private val tail: Map<K, V>) : AbstractMap<K, V>() {
    private val own = tail.entries.filter { it.key !in lead }

    override val size: Int get() = lead.size + own.size

    override fun containsKey(key: K): Boolean = key in lead || key in tail

    override fun get(key: K): V? = lead[key] ?: tail[key]

    override val entries: Set<Map.Entry<K, V>> = object : AbstractSet<Map.Entry<K, V>>() {
        override val size: Int get() = this@JoinedMap.size

        override fun iterator(): Iterator<Map.Entry<K, V>> = (lead.entries.asSequence() + own.asSequence()).iterator()
    }
}

/** [head]'s items, then [tail]'s, read through, never copied. */
internal class JoinedList<T>(private val head: List<T>, private val tail: List<T>) : AbstractList<T>() {
    override val size: Int get() = head.size + tail.size

    override fun get(index: Int): T = if (index < head.size) head[index] else tail[index - head.size]
}

/** [base]'s items but at the places [patches] names, read through: [base] itself where that was one, its patches kept. */
internal fun <T> patchedList(base: List<T>, patches: Map<Int, T>): List<T> =
    if (base is PatchedList) PatchedList(base.base, base.patches + patches) else PatchedList(base, patches)

private class PatchedList<T>(val base: List<T>, val patches: Map<Int, T>) : AbstractList<T>() {
    override val size: Int get() = base.size

    override fun get(index: Int): T = patches[index] ?: base[index]
}

/**
 * [base]'s entries but those of the keys [gone], with [overlay]'s in place of or after them, read through and never
 * copied: what was found of the volumes an edit left as they were, with what was found of those it made anew where they
 * stood ([patchedMap]).
 */
internal class PatchedMap<K, V> private constructor(
    private val base: Map<K, V>,
    private val gone: Set<K>,
    private val overlay: Map<K, V>,
) : AbstractMap<K, V>() {
    // How many of [base]'s keys are gone or given another value.
    private val hidden = (gone.asSequence() + overlay.keys.asSequence().filter { it !in gone }).count { it in base }

    override val size: Int get() = base.size - hidden + overlay.size

    override fun containsKey(key: K): Boolean = key in overlay || (key !in gone && key in base)

    override fun get(key: K): V? = overlay[key] ?: if (key in gone) null else base[key]

    override val entries: Set<Map.Entry<K, V>> = object : AbstractSet<Map.Entry<K, V>>() {
        override val size: Int get() = this@PatchedMap.size

        override fun iterator(): Iterator<Map.Entry<K, V>> =
            (base.entries.asSequence().filter { it.key !in gone && it.key !in overlay } + overlay.entries.asSequence()).iterator()
    }

    companion object {
        /** [map] without the keys [removed] and with [added]'s entries: [map]'s own base where it was one, never chained. */
        fun <K, V> of(map: Map<K, V>, removed: Collection<K>, added: Map<K, V>): Map<K, V> {
            val patched = map as? PatchedMap<K, V>
            val base = patched?.base ?: map
            val gone = HashSet(patched?.gone.orEmpty())
            val overlay = HashMap(patched?.overlay.orEmpty())
            removed.forEach { key ->
                overlay.remove(key)
                if (key in base) gone += key
            }
            added.forEach { (key, value) ->
                gone.remove(key)
                if (base[key] === value) overlay.remove(key) else overlay[key] = value
            }
            return PatchedMap(base, gone, overlay)
        }
    }
}
