package dittocad.kernel.topology

// Each unchanged hole keeps a reference to the original face. One entry takes it straight to the current face.
internal class Owners(private val byOriginal: Trie<Face, Face> = Trie.empty(), private val originalOf: Trie<Face, Face> = Trie.empty()) {
    fun changed(face: Face): Boolean = byOriginal[face] != null

    fun current(face: Face): Face = byOriginal[face] ?: face

    fun withRims(rims: RimChanges): Owners = rims.before.entries.fold(this) { owners, (now, old) ->
        val original = owners.originalOf[old] ?: old
        Owners(owners.byOriginal.put(original, now), owners.originalOf.remove(old).put(now, original))
    }

    fun without(gone: Set<Face>): Owners = gone.fold(this) { owners, face ->
        val original = owners.originalOf[face]
        if (original == null) owners else Owners(owners.byOriginal.remove(original), owners.originalOf.remove(face))
    }
}

// Both uses of each closed edge move together, in place in their loops and with the same directions.
internal class RimKeys(private val rims: RimChanges) {
    private val uses = rims.changed.flatMap { (face, indices) ->
        val old = rims.before.getValue(face)
        indices.map { old.loops[it].coedges.single() to face.loops[it].coedges.single() }
    }.toMap()
    private val edges = uses.entries.associate { (old, now) -> old.edge to now.edge }
    private val vertices = edges.entries.associate { (old, now) -> old.startVertex to now.startVertex }

    fun carry(from: Body, body: Body): List<Edge> {
        val faces = body.faces
        Lookup.FACES_OF.rekey(from.facesOfHeld, body.facesOfHeld, faces, edges)
        Lookup.FACES_AT.rekey(from.facesAtHeld, body.facesAtHeld, faces, vertices)
        Lookup.USES_OF.rekey(from.usesOfHeld, body.usesOfHeld, faces, edges) { values ->
            values.map { (owner, use) -> owner to uses.getValue(use) }
        }
        return edges.values.toList()
    }

    private fun <K : Any, V : Any> Lookup<K, V>.rekey(
        from: TillRest<Map<K, List<V>>>,
        into: TillRest<Map<K, List<V>>>,
        faces: List<Face>,
        keys: Map<K, K>,
        values: (List<V>) -> List<V> = { it },
    ) {
        if (!from.isInitialized()) return
        val kept = indexOf(from)
        val trie = keys.entries.fold(kept.trie) { index, (old, now) ->
            index.remove(old).put(now, values(checkNotNull(kept.trie[old])))
        }
        into.seed(LookupMap(trie, this, kept.owners.withRims(rims)) { keysOf(faces) })
    }
}
