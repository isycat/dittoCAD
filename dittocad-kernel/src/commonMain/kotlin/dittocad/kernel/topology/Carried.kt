package dittocad.kernel.topology

/**
 * Where a face stands in its body's order: faces compare as their places in the list do. A face made in place of
 * another takes that one's place and its own number after it; a face added after the rest takes a place past every
 * other. So a body made from another by changing a few faces orders them without numbering every face again.
 */
internal class Rank(private val path: IntArray) : Comparable<Rank> {
    override fun compareTo(other: Rank): Int {
        val shared = minOf(path.size, other.path.size)
        val differs = (0 until shared).firstOrNull { path[it] != other.path[it] }
        return if (differs != null) path[differs].compareTo(other.path[differs]) else path.size.compareTo(other.path.size)
    }

    /** The place of the [index]th face made in place of the one at this place. */
    fun inPlace(index: Int): Rank = Rank(path + index)

    companion object {
        fun of(place: Int): Rank = Rank(intArrayOf(place))
    }
}

/** Each face's [Rank] in a body, and the last place a face added after the rest took. */
internal class Ranked(val ranks: Trie<Face, Rank>, val last: Int) {
    /** These ranks with each face of [replaced]'s keys made as its faces, in its place, and [appended] after the rest. */
    fun carried(replaced: Map<Face, List<Face>>, appended: List<Face>): Ranked {
        val gone = replaced.mapValues { (face, _) -> checkNotNull(ranks[face]) { "a face made anew is the body's" } }
        val left = replaced.keys.fold(ranks) { kept, face -> kept.remove(face) }
        val inPlace = replaced.entries.fold(left) { made, (face, faces) ->
            faces.withIndex().fold(made) { into, (index, now) -> into.put(now, gone.getValue(face).inPlace(index)) }
        }
        return Ranked(
            appended.withIndex().fold(inPlace) { into, (index, now) -> into.put(now, Rank.of(last + 1 + index)) },
            last + appended.size,
        )
    }

    companion object {
        fun of(faces: List<Face>): Ranked =
            Ranked(faces.withIndex().fold(Trie.empty()) { into, (index, face) -> into.put(face, Rank.of(index)) }, faces.size - 1)
    }
}

/**
 * One of a body's lookups, from a key to what the faces holding it give, in the body's order of faces: each face's
 * [entriesOf], each value told by its face ([ownerOf]). A face's entries come in its own order.
 */
internal class Lookup<K : Any, V : Any>(val entriesOf: (Face) -> List<Pair<K, V>>, val ownerOf: (V) -> Face) {
    /** [from] with the entries of the faces [gone] taken out and those of [added] put in, each list in the order [rankOf] says. */
    fun carried(from: Trie<K, List<V>>, gone: Set<Face>, added: List<Face>, rankOf: (Face) -> Rank): Trie<K, List<V>> {
        val left = gone.fold(from) { trie, face ->
            entriesOf(face).fold(trie) { into, (key, _) ->
                val kept = into[key]?.filter { ownerOf(it) !in gone }
                when {
                    kept == null -> into
                    kept.isEmpty() -> into.remove(key)
                    else -> into.put(key, kept)
                }
            }
        }
        val order = compareBy<V> { rankOf(ownerOf(it)) }
        return added.fold(left) { trie, face ->
            entriesOf(face).fold(trie) { into, (key, value) -> into.put(key, (into[key].orEmpty() + value).sortedWith(order)) }
        }
    }

    /** The keys of [faces]' entries, each once, in the order the faces and their entries come. */
    fun keysOf(faces: List<Face>): List<K> = faces.flatMap { face -> entriesOf(face).map { it.first } }.distinct()

    companion object {
        val FACES_OF = Lookup<Edge, Face>({ face -> face.edges.map { it to face } }, { it })
        val USES_OF = Lookup<Edge, Pair<Face, Coedge>>(
            { face -> face.loops.flatMap { it.coedges }.map { it.edge to (face to it) } },
            { it.first },
        )
        val FACES_AT = Lookup<Vertex, Face>(
            { face -> face.loops.flatMap { it.coedges }.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().map { it to face } },
            { it },
        )
        val CALLED = Lookup<FaceName, Face>({ face -> listOf(face.name to face) }, { it })
        val ANSWERING = Lookup<FaceName, Face>({ face -> face.origins.map { it to face } }, { it })
    }
}

/** A body's lookup kept in a [Trie], walked in the order [keysInOrder] gives, the body's own, never the trie's. */
internal class TrieMap<K : Any, V : Any>(val trie: Trie<K, V>, keysInOrder: () -> List<K>) : AbstractMap<K, V>() {
    private val ordered: List<K> by lazy(keysInOrder)

    override val size: Int get() = trie.size

    override fun get(key: K): V? = trie[key]

    override fun containsKey(key: K): Boolean = trie[key] != null

    override val entries: Set<Map.Entry<K, V>> by lazy {
        ordered.mapTo(LinkedHashSet()) { key -> Kept(key, checkNotNull(trie[key]) { "a key in order is in the trie" }) }
    }

    private class Kept<K, V>(override val key: K, override val value: V) : Map.Entry<K, V>
}

/**
 * The body of [faces], made from [from] by making each face of [replaced]'s keys as its faces in its place and adding
 * [appended] after the rest, every other face kept as it was: the lookups [from] has made are carried to it, changed
 * where those faces are, at the cost of the faces changed, and it knows what it kept ([Body.Descent]).
 */
internal fun carriedBody(from: Body, faces: List<Face>, replaced: Map<Face, List<Face>>, appended: List<Face>): Body {
    val body = Body(faces)
    val added = replaced.values.flatten() + appended
    body.descent = Body.Descent(from, replaced.keys, added.toSet())
    val ranked = from.ranksHeld.value.carried(replaced, appended)
    body.ranksHeld.seed(ranked)
    val change =
        Change(replaced.keys, added, faces) { face -> checkNotNull(ranked.ranks[face]) { "every face of a carried body is ranked" } }
    change.carry(from.facesOfHeld, body.facesOfHeld, Lookup.FACES_OF)
    change.carry(from.usesOfHeld, body.usesOfHeld, Lookup.USES_OF)
    change.carry(from.facesAtHeld, body.facesAtHeld, Lookup.FACES_AT)
    change.carry(from.calledHeld, body.calledHeld, Lookup.CALLED)
    change.carry(from.answeringHeld, body.answeringHeld, Lookup.ANSWERING)
    return body
}

/** The faces [gone] from a body and those [added] to it, the new body's [faces], and where each stands ([rankOf]). */
private class Change(val gone: Set<Face>, val added: List<Face>, val faces: List<Face>, val rankOf: (Face) -> Rank) {
    // A lookup [from] has not made is not made for this: the new body makes it from its faces when asked.
    fun <K : Any, V : Any> carry(from: TillRest<Map<K, List<V>>>, into: TillRest<Map<K, List<V>>>, lookup: Lookup<K, V>) {
        if (!from.isInitialized()) return
        val trie = lookup.carried(trieOf(from), gone, added, rankOf)
        into.seed(TrieMap(trie) { lookup.keysOf(faces) })
    }
}

// The lookup as a trie: made from its map once, and kept in its place, the map walked in the same order.
private fun <K : Any, V : Any> trieOf(held: TillRest<Map<K, List<V>>>): Trie<K, List<V>> = held.value.let { map ->
    (map as? TrieMap<K, List<V>>)?.trie
        ?: map.entries.fold(Trie.empty<K, List<V>>()) { trie, (key, value) -> trie.put(key, value) }.also { trie ->
            val keys = map.keys.toList()
            held.seed(TrieMap(trie) { keys })
        }
}
