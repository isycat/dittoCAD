package dittocad.kernel.topology

import dittocad.kernel.geometry.Surface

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

/** Each face's [Rank] in a body, its faces in a tree of runs in that order ([Runs]), and the last place a face added after the rest took. */
internal class Ranked(val ranks: Trie<Face, Rank>, val runs: Runs?, val last: Int) {
    fun rankOf(face: Face): Rank = checkNotNull(ranks[face]) { "every face of a body is ranked" }

    /** These ranks with each face of [replaced]'s keys made as its faces, in its place, and [appended] after the rest. */
    fun carried(replaced: Map<Face, List<Face>>, appended: List<Face>): Ranked {
        val gone = replaced.mapValues { (face, _) -> rankOf(face) }
        val left = replaced.keys.fold(ranks) { kept, face -> kept.remove(face) }
        val inPlace = replaced.entries.fold(left) { made, (face, faces) ->
            val rank = gone.getValue(face)
            faces.withIndex().fold(made) { into, (index, now) -> into.put(now, if (faces.size == 1) rank else rank.inPlace(index)) }
        }
        val all = appended.withIndex().fold(inPlace) { into, (index, now) -> into.put(now, Rank.of(last + 1 + index)) }
        val rankOf = { face: Face -> checkNotNull(all[face] ?: ranks[face]) { "every face of a body is ranked" } }
        val swapped = replaced.entries.fold(runs) { tree, (face, faces) ->
            Runs.changed(tree, gone.getValue(face), rankOf) { run ->
                val at = run.indexOfFirst { it === face }
                check(at >= 0) { "a face made anew is in its run" }
                run.take(at) + faces + run.drop(at + 1)
            }
        }
        val grown = if (appended.isEmpty()) swapped else Runs.changed(swapped, Rank.of(last + 1), rankOf) { run -> run.toList() + appended }
        return Ranked(all, grown, last + appended.size)
    }

    companion object {
        /**
         * The ranks of [faces], each its place. Faces read from a tree of runs are put in a tree made anew, ranked as
         * these ranks are, the same faces in the same order.
         */
        fun of(faces: List<Face>): Ranked {
            val ranks = faces.withIndex().fold(Trie.empty<Face, Rank>()) { into, (index, face) -> into.put(face, Rank.of(index)) }
            val runs = Runs.of(faces) { checkNotNull(ranks[it]) }
            (faces as? RunFaces)?.tree = runs
            return Ranked(ranks, runs, faces.size - 1)
        }
    }
}

// Equal planes can have many pieces. A changed piece remakes only its run, as in the body's own list.
internal class Supports private constructor(private val on: Trie<Surface, Runs>) {
    operator fun get(surface: Surface): List<Face> = on[surface]?.let(::RunFaces).orEmpty()

    fun carried(was: Ranked, gone: Set<Face>, now: Ranked, added: List<Face>): Supports {
        val kept = gone.fold(on) { left, face ->
            val support = face.surface
            val runs = Runs.changed(left[support], was.rankOf(face), was::rankOf) { it.filterNot { old -> old === face } }
            if (runs == null) left.remove(support) else left.put(support, runs)
        }
        return Supports(
            added.fold(kept) { made, face ->
                val support = face.surface
                val runs = Runs.changed(made[support], now.rankOf(face), now::rankOf) { (it + face).sortedBy(now::rankOf) }
                made.put(support, checkNotNull(runs))
            },
        )
    }

    companion object {
        fun of(faces: List<Face>, ranked: Ranked): Supports = Supports(
            faces.groupBy(Face::surface).entries.fold(Trie.empty<Surface, Runs>()) { into, (surface, group) ->
                into.put(surface, checkNotNull(Runs.of(group, ranked::rankOf)))
            },
        )
    }
}

/**
 * One of a body's lookups, from a key to what the faces holding it give, in the body's order of faces: each face's
 * [entriesOf], each value told by its face ([ownerOf]). A face's entries come in its own order.
 */
internal class Lookup<K : Any, V : Any>(
    val entriesOf: (Face) -> List<Pair<K, V>>,
    val ownerOf: (V) -> Face,
    val withOwner: (V, Face) -> V,
) {
    /** [from] with the entries of the faces [gone] taken out and those of [added] put in, each list in the order [rankOf] says. */
    fun carried(from: LookupMap<K, V>, gone: Set<Face>, added: List<Face>, rankOf: (Face) -> Rank, owners: Owners): Trie<K, List<V>> {
        val left = gone.fold(from.trie) { trie, face ->
            entriesOf(face).fold(trie) { into, (key, _) ->
                val kept = into[key]?.filter { from.owners.current(ownerOf(it)) !in gone }
                when {
                    kept == null -> into
                    kept.isEmpty() -> into.remove(key)
                    else -> into.put(key, kept)
                }
            }
        }
        val order = compareBy<V> { rankOf(owners.current(ownerOf(it))) }
        return added.fold(left) { trie, face ->
            entriesOf(face).fold(trie) { into, (key, value) -> into.put(key, (into[key].orEmpty() + value).sortedWith(order)) }
        }
    }

    /** The keys of [faces]' entries, each once, in the order the faces and their entries come. */
    fun keysOf(faces: List<Face>): List<K> = faces.flatMap { face -> entriesOf(face).map { it.first } }.distinct()

    companion object {
        val FACES_OF = Lookup<Edge, Face>({ face -> face.edges.map { it to face } }, { it }, { _, face -> face })
        val USES_OF = Lookup<Edge, Pair<Face, Coedge>>(
            { face -> face.loops.flatMap { it.coedges }.map { it.edge to (face to it) } },
            { it.first },
            { value, face -> face to value.second },
        )
        val FACES_AT = Lookup<Vertex, Face>(
            { face -> face.loops.flatMap { it.coedges }.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().map { it to face } },
            { it },
            { _, face -> face },
        )
        val CALLED = Lookup<FaceName, Face>({ face -> listOf(face.name to face) }, { it }, { _, face -> face })
        val ANSWERING = Lookup<FaceName, Face>({ face -> face.origins.map { it to face } }, { it }, { _, face -> face })
    }
}

/** A body's lookup kept in a [Trie], walked in the order [keysInOrder] gives, the body's own, never the trie's. */
internal open class TrieMap<K : Any, V : Any>(val trie: Trie<K, V>, keysInOrder: () -> List<K>) : AbstractMap<K, V>() {
    private val ordered: List<K> by lazy(keysInOrder)

    override val size: Int get() = trie.size

    override fun get(key: K): V? = trie[key]

    override fun containsKey(key: K): Boolean = trie[key] != null

    override val entries: Set<Map.Entry<K, V>> by lazy {
        ordered.mapTo(LinkedHashSet()) { key -> Kept(key, checkNotNull(get(key)) { "a key in order is in the trie" }) }
    }

    private class Kept<K, V>(override val key: K, override val value: V) : Map.Entry<K, V>
}

internal class LookupMap<K : Any, V : Any>(
    trie: Trie<K, List<V>>,
    private val lookup: Lookup<K, V>,
    val owners: Owners = Owners(),
    keysInOrder: () -> List<K>,
) : TrieMap<K, List<V>>(trie, keysInOrder) {
    override fun get(key: K): List<V>? {
        val values = trie[key] ?: return null
        if (values.none { owners.changed(lookup.ownerOf(it)) }) return values
        return values.map { entry ->
            val owner = lookup.ownerOf(entry)
            val face = owners.current(owner)
            if (owner === face) entry else lookup.withOwner(entry, face)
        }
    }
}

/**
 * The body made from [from] by making each face of [replaced]'s keys as its faces in its place and adding [appended]
 * after the rest, every other face kept as it was, its faces the tree of [from]'s changed there ([RunFaces]): the lookups [from] has made are carried to it, changed
 * where those faces are, at the cost of the faces changed, and it knows what it kept ([Body.Descent]).
 */
internal fun carriedBody(from: Body, replaced: Map<Face, List<Face>>, appended: List<Face>, passing: Boolean = false): Body =
    carriedWith(from, replaced, appended, passing).also { (body, descent) -> body.descent = descent }.first

internal fun carriedRims(from: Body, replaced: Map<Face, List<Face>>, rims: RimChanges): Body =
    carriedWith(from, replaced, emptyList(), rims = rims).also { (body, descent) -> body.descent = descent }.first

/**
 * [carriedBody] with how it was made from [from], which the body itself is not told: what is kept with [from] of its
 * faces is not read of a body that knows no descent, so a body whose faces made stand for others in more than place,
 * as a Boolean's pieces do, carries the lookups alone.
 */
internal fun carriedWith(
    from: Body,
    replaced: Map<Face, List<Face>>,
    appended: List<Face>,
    passing: Boolean = false,
    rims: RimChanges? = null,
): Pair<Body, Body.Descent> {
    // What the check of the body made asks of it, carried: made for [from] where it has not been, once for a chain of bodies.
    val shelled = from.shelledHeld.value
    val faceLevels = from.faceLevelsHeld.value
    val edgeLevels = from.edgeLevelsHeld.value
    from.facesAtHeld.value
    from.calledHeld.value
    from.answeringHeld.value
    val ranked = from.ranksHeld.value.carried(replaced, appended)
    val faces = RunFaces(ranked.runs)
    val body = Body(faces, motion = null, known = null)
    val added = replaced.values.flatten() + appended
    // A body passed through on the way to the one made, as a blend's faces before those meeting across a face are made
    // one, is told as no step: the body made is told as made from what that one was made from.
    val through = from.descent?.takeIf { passing && it.added != null }
    val madeBefore = through?.added.orEmpty()
    val descent = if (through == null) {
        Body.Descent(from, replaced.keys, added.toSet(), rims)
    } else {
        Body.Descent(through.from, through.gone + replaced.keys.filterNot { it in madeBefore }, madeBefore - replaced.keys + added)
    }
    body.ranksHeld.seed(ranked)
    val change = Change(replaced.keys, added, faces, ranked::rankOf)
    val edgesAdded = if (rims == null) {
        change.carry(from.facesOfHeld, body.facesOfHeld, Lookup.FACES_OF)
        change.carry(from.usesOfHeld, body.usesOfHeld, Lookup.USES_OF)
        change.carry(from.facesAtHeld, body.facesAtHeld, Lookup.FACES_AT)
        added.flatMap { it.edges }.distinct().filterNot { from.holds(it) }
    } else {
        RimKeys(rims).carry(from, body)
    }
    if (from.supportsHeld.isInitialized() && added.all(Face::surfaceKnown)) {
        body.supportsHeld.seed(from.supportsHeld.value.carried(from.ranksHeld.value, replaced.keys, ranked, added))
    }
    change.carry(from.calledHeld, body.calledHeld, Lookup.CALLED)
    change.carry(from.answeringHeld, body.answeringHeld, Lookup.ANSWERING)
    val shells = rims?.let { shelled.withRims(from, it) } ?: shelled.carried(from, body, replaced.keys, added, madeBefore)
    shells?.let(body.shelledHeld::seed)
    body.faceLevelsHeld.seed(faceLevels.carried(added, { it.box }) { body.holds(it) })
    if (from.holdLevelsHeld.isInitialized()) {
        body.holdLevelsHeld.seed(from.holdLevelsHeld.value.carried(added, { it.holding }) { body.holds(it) })
    }
    body.edgeLevelsHeld.seed(edgeLevels.carried(edgesAdded, { it.box }) { body.holds(it) })
    return body to descent
}

/**
 * The body of [faces], made from [from] where they are its faces but for a few, the kept ones in its order
 * ([carriedWith]), with how it was made, which it is not told: each run of faces made stands in place of the faces of [from] gone there, and those after its last
 * face are added after the rest. Null where none of its faces is kept, or where faces made stand between two kept
 * faces that had none between them: such a body is made of its faces alone.
 */
internal fun descendedBody(from: Body, faces: List<Face>): Pair<Body, Body.Descent>? {
    val ranked = from.ranksHeld.value
    val kept = faces.filter { from.holds(it) }
    if (kept.isEmpty() || kept.zipWithNext().any { (one, next) -> ranked.rankOf(one) >= ranked.rankOf(next) }) return null
    val before = from.faces.iterator()
    val replaced = LinkedHashMap<Face, List<Face>>()
    var made = ArrayList<Face>()
    for (face in faces) {
        if (!from.holds(face)) {
            made += face
            continue
        }
        val gone = generateSequence { before.next() }.takeWhile { it !== face }.toList()
        if (gone.isEmpty() && made.isNotEmpty()) return null
        gone.forEachIndexed { index, old -> replaced[old] = if (index == 0) made else emptyList() }
        made = ArrayList()
    }
    val last = before.asSequence().toList()
    last.forEachIndexed { index, old -> replaced[old] = if (index == 0) made else emptyList() }
    return carriedWith(from, replaced, if (last.isEmpty()) made else emptyList())
}

/**
 * This body with each of [changed]'s keys made as its faces, in its place, still told as made from what it was made from
 * where it is ([carriedBody]).
 */
internal fun Body.withFaces(changed: Map<Face, List<Face>>): Body = when {
    changed.isEmpty() -> this
    faces is RunFaces -> carriedBody(this, changed, emptyList(), passing = true)
    else -> Body(faces.flatMap { changed[it] ?: listOf(it) }, motion)
}

/** [Body.edgesEnding], asked of the carried faces at [vertex] so the edges of the rest are not walked. */
internal fun Body.edgesAround(vertex: Vertex): List<Edge> = edgesEnding(vertex)

/** The faces [gone] from a body and those [added] to it, the new body's [faces], and where each stands ([rankOf]). */
private class Change(val gone: Set<Face>, val added: List<Face>, val faces: List<Face>, val rankOf: (Face) -> Rank) {
    // A lookup [from] has not made is not made for this: the new body makes it from its faces when asked.
    fun <K : Any, V : Any> carry(from: TillRest<Map<K, List<V>>>, into: TillRest<Map<K, List<V>>>, lookup: Lookup<K, V>) {
        if (!from.isInitialized()) return
        val kept = lookup.indexOf(from)
        val owners = kept.owners
        // A face put back by identity may itself stand for another face. Give that face its own entries first.
        val restored = added.filter(owners::changed).map(owners::current).filterNot { it in gone }
        val remove = if (restored.isEmpty()) gone else gone + restored
        val insert = if (restored.isEmpty()) added else added + restored
        val left = owners.without(remove)
        val trie = lookup.carried(kept, remove, insert, rankOf, left)
        into.seed(LookupMap(trie, lookup, left) { lookup.keysOf(faces) })
    }
}

// The lookup as a trie: made from its map once, and kept in its place, the map walked in the same order.
internal fun <K : Any, V : Any> Lookup<K, V>.indexOf(held: TillRest<Map<K, List<V>>>): LookupMap<K, V> {
    val map = held.value
    (map as? LookupMap<K, V>)?.let { return it }
    val trie = map.entries.fold(Trie.empty<K, List<V>>()) { into, (key, value) -> into.put(key, value) }
    val keys = map.keys.toList()
    return LookupMap(trie, this) { keys }.also(held::seed)
}
