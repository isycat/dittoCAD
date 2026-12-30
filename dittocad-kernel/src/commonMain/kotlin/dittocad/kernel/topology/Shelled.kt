package dittocad.kernel.topology

import dittocad.kernel.math.Aabb

/**
 * Which shell of a body each face lies in, by number, how many shells there are, and each shell's Euler characteristic
 * (`V - E + F - (L - F)`), with how many of them no shell may have ([troubled]: odd, or above two). A body made from
 * another by changing a few faces carries them where the faces made join the rest just as those gone did
 * ([carried]), at the cost of the faces changed.
 */
internal class Shelled(
    private val ids: Trie<Face, Int>,
    val count: Int,
    private val characteristics: Trie<Int, Int>,
    val troubled: Int,
    /** Whether these were carried from the body this one was made from, each shell holding a face kept ([carried]). */
    val carried: Boolean = false,
    /** For each shell the faces made changed, a face of it that body had: the shell still faces as it did. */
    private val witnesses: Map<Int, Face> = emptyMap(),
    /** A number no shell has had. */
    private val next: Int = count,
    /**
     * Where not [carried]: a face of each shell that holds no face kept, so may face either way, and the boxes of the
     * shells made or taken away whole, where a shell may have come to be held as a void or no longer be: the shells
     * asked which way they face ([Asked]). Null where every shell is asked: found whole, or carried from such.
     */
    val asked: Asked? = null,
) {
    /** The shells to ask which way they face: those of [faces], and those with a face meeting one of [around]. */
    class Asked(val faces: List<Face>, val around: List<Aabb>) {
        operator fun plus(other: Asked): Asked = Asked(faces + other.faces, around + other.around)

        companion object {
            val NONE = Asked(emptyList(), emptyList())
        }
    }

    fun shellOf(face: Face): Int = checkNotNull(ids[face]) { "every face of a body is in a shell" }

    // A one-for-one rim change preserves incidence and Euler counts. A kept neighbour witnesses the shell's orientation.
    fun withRims(before: Body, rims: RimChanges): Shelled? {
        val gone = rims.before.values.toSet()
        val byShell = rims.before.keys.groupBy { shellOf(rims.before.getValue(it)) }
        val kept = byShell.mapValues { (_, faces) ->
            faces.firstNotNullOfOrNull { face ->
                val old = rims.before.getValue(face)
                val indices = rims.changed.getValue(face)
                val at = old.loops.indices.firstOrNull { it !in indices }
                at?.let { before.facesOn(old.loops[it].coedges.first().edge).firstOrNull { other -> other !in gone } }
            } ?: return null
        }
        val now = rims.before.entries.fold(ids) { into, (face, old) -> into.remove(old).put(face, shellOf(old)) }
        return Shelled(now, count, characteristics, troubled, true, kept, next, Asked.NONE)
    }

    /**
     * These shells in [after], made from [before] by taking out the faces [gone] and putting in those [added]; null where
     * the faces made do not join the rest as those gone did, the shells then found again whole. Each connected patch of
     * faces gone met the faces kept along edges of its own; where a patch of faces made meets the kept faces along just
     * those edges, any two kept faces the one joined the other joins, and nothing else: the kept faces fall into the same
     * shells, and each patch made lies in the shell of the patch it stands for. [madeBefore], the faces made by the
     * step that made [before], where [after] is told as made from the body before it ([carriedBody]).
     */
    fun carried(before: Body, after: Body, gone: Set<Face>, added: List<Face>, madeBefore: Set<Face> = emptySet()): Shelled? {
        if (gone.isEmpty() && added.isEmpty()) {
            val held = if (madeBefore.isEmpty()) emptyMap() else witnesses
            val still = if (madeBefore.isEmpty()) Asked.NONE else asked
            return Shelled(ids, count, characteristics, troubled, carried || madeBefore.isEmpty(), held, next, still)
        }
        val made = added.toCollection(LinkedHashSet())
        // A patch meeting no face kept is a whole shell: gone, or made anew with a number of its own.
        val (goneRims, goneWhole) = patches(gone, before.facesOf).partition { it.rim.isNotEmpty() }
        val (madeRims, madeWhole) = patches(made, after.facesOf).partition { it.rim.isNotEmpty() }
        val byRim = madeRims.associateBy { it.rim }
        val paired = goneRims.associateWith { byRim[it.rim] }
        val matched = goneRims.size == madeRims.size && byRim.size == madeRims.size && paired.values.toSet().size == goneRims.size
        if (!matched || paired.values.any { it == null }) return null
        return Step(
            before,
            after,
            gone,
            made,
            madeBefore,
            Patches(
                paired.mapValues {
                    checkNotNull(it.value)
                },
                goneWhole,
                madeWhole,
            ),
        ).shelled()
    }

    /** Each patch gone with the patch made that stands for it ([paired]), and the patches gone and made that are whole shells. */
    private class Patches(val paired: Map<Patch, Patch>, val goneWhole: List<Patch>, val madeWhole: List<Patch>)

    /** One step's carrying, of the [patches] the faces [gone] and those [made] fall in. */
    private inner class Step(
        val before: Body,
        val after: Body,
        val gone: Set<Face>,
        val made: Set<Face>,
        val madeBefore: Set<Face>,
        val patches: Patches,
    ) {
        val paired = patches.paired
        val numbered = patches.madeWhole.withIndex().associate { (index, patch) -> patch to next + index }
        val wholeGone = patches.goneWhole.mapTo(LinkedHashSet()) { shellOf(it.faces.first()) }
        val now: Trie<Face, Int> = (paired.entries.map { (was, into) -> into to shellOf(was.faces.first()) } + numbered.toList())
            .fold(ids) { trie, (patch, shell) -> patch.faces.fold(trie) { put, face -> put.put(face, shell) } }
            .let { trie -> gone.filterNot { it in made }.fold(trie) { left, face -> left.remove(face) } }
        var troubledNow = troubled

        fun shellNow(face: Face): Int = checkNotNull(now[face]) { "every face of a body is in a shell" }

        fun shelled(): Shelled {
            val counted = numbered.entries.fold(wholeGone.fold(changed()) { trie, shell -> without(trie, shell) }) { trie, (patch, shell) ->
                val characteristic = characteristicOf(patch.faces)
                if (troubles(characteristic)) troubledNow++
                trie.put(shell, characteristic)
            }
            val found = witnessed()
            val kept = (madeBefore.isEmpty() || carried) && paired.keys.all { shellOf(it.faces.first()) in found } &&
                wholeGone.isEmpty() && numbered.isEmpty()
            val shells = count - wholeGone.size + numbered.size
            return Shelled(now, shells, counted, troubledNow, kept, found - wholeGone, next + numbered.size, asked(found))
        }

        // The shells this step leaves unproven, with those the step before left so where this one is told from it. A
        // shell made whole may hold another as a void, or one taken away whole may have held one: those within its box.
        private fun asked(found: Map<Int, Face>): Asked? {
            val earlier = when {
                madeBefore.isEmpty() -> Asked.NONE
                else -> asked?.let { was -> Asked(was.faces.mapNotNull(::standingFor), was.around) } ?: return null
            }
            val unwitnessed = paired.entries.filter { (was, _) -> shellOf(was.faces.first()) !in found }.map { it.value.faces.first() }
            val whole = patches.goneWhole + numbered.keys
            return earlier + Asked(unwitnessed + numbered.keys.map { it.faces.first() }, whole.map { patch -> boxOf(patch.faces) })
        }

        // A face asked of, or one of its shell made in its place where this step took it away; none where its shell went whole.
        private fun standingFor(face: Face): Face? = when (face) {
            !in gone -> face
            else -> paired.entries.firstOrNull { face in it.key.faces }?.value?.faces?.first()
        }

        // Each shell's characteristic changed by the faces, edges and corners the patches took out and put in: `F - (L - F)`
        // counts a face twice less its loops. Whole shells gone or made are counted apart.
        private fun changed(): Trie<Int, Int> {
            val change = LinkedHashMap<Int, Int>()
            val add = { shell: Int, by: Int -> change[shell] = (change[shell] ?: 0) + by }
            val goneFaces = paired.keys.flatMap { it.faces }
            val madeFaces = paired.values.flatMap { it.faces }
            goneFaces.forEach { add(shellOf(it), it.loops.size - 2) }
            madeFaces.forEach { add(shellNow(it), 2 - it.loops.size) }
            val edges = (goneFaces.asSequence() + madeFaces.asSequence()).flatMap { it.edges }.toSet()
            // A shell gone or made whole is counted from its own faces: an edge the faces gone had may bound one made whole.
            val counts = { shell: Int -> shell !in wholeGone && shell < next }
            edges.forEach { edge ->
                before.facesOf[edge]?.firstOrNull()?.let(::shellOf)?.takeIf(counts)?.let { add(it, 1) }
                after.facesOf[edge]?.firstOrNull()?.let(::shellNow)?.takeIf(counts)?.let { add(it, -1) }
            }
            edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }.forEach { vertex ->
                before.facesAt[vertex].orEmpty().mapTo(LinkedHashSet(), ::shellOf).filter(counts).forEach { add(it, -1) }
                after.facesAt[vertex].orEmpty().mapTo(LinkedHashSet(), ::shellNow).filter(counts).forEach { add(it, 1) }
            }
            return change.entries.filter { it.value != 0 }.fold(characteristics) { trie, (shell, by) ->
                val was = checkNotNull(trie[shell]) { "every shell has its characteristic" }
                if (troubles(was)) troubledNow--
                if (troubles(was + by)) troubledNow++
                trie.put(shell, was + by)
            }
        }

        private fun without(trie: Trie<Int, Int>, shell: Int): Trie<Int, Int> {
            if (troubles(checkNotNull(trie[shell]) { "every shell has its characteristic" })) troubledNow--
            return trie.remove(shell)
        }

        // Each shell a patch made lies in keeps a face the body it was told from had: one beside the patch, or, told from
        // the body before one passed through, the one that body's step kept there, where this step did not take it.
        private fun witnessed(): Map<Int, Face> {
            val earlier = if (madeBefore.isEmpty()) emptyMap() else witnesses.filterValues { it !in gone }
            val other = { face: Face -> face !in made && face !in madeBefore }
            return earlier + paired.entries.mapNotNull { (was, into) ->
                val shell = shellOf(was.faces.first())
                val beside = into.rim.firstNotNullOfOrNull { edge -> after.facesOf[edge].orEmpty().firstOrNull(other) }
                (beside ?: earlier[shell])?.let { shell to it }
            }
        }
    }

    /** The faces of one connected patch and the edges along which it meets faces not in it. */
    private class Patch(val faces: List<Face>, val rim: Set<Edge>)

    companion object {
        /** The shells of [body], each found whole. */
        fun of(body: Body): Shelled {
            val shells = body.shells
            val ids = shells.withIndex().fold(Trie.empty<Face, Int>()) { trie, (index, shell) ->
                shell.fold(trie) { into, face -> into.put(face, index) }
            }
            val chars = shells.map(::characteristicOf)
            val characteristics = chars.withIndex().fold(Trie.empty<Int, Int>()) { trie, (index, ch) ->
                trie.put(index, ch)
            }
            val troubled = chars.count(::troubles)
            return Shelled(ids, shells.size, characteristics, troubled)
        }

        private fun boxOf(faces: List<Face>): Aabb = faces.map { it.box }.reduce(Aabb::union)

        /** The Euler characteristic of the faces of one [shell]. */
        fun characteristicOf(shell: List<Face>): Int {
            val edges = LinkedHashSet<Edge>()
            val vertices = LinkedHashSet<Vertex>()
            var loops = 0
            for (face in shell) {
                loops += face.loops.size
                for (edge in face.edges) {
                    if (edges.add(edge)) {
                        vertices += edge.startVertex
                        vertices += edge.endVertex
                    }
                }
            }
            return vertices.size - edges.size + shell.size - (loops - shell.size)
        }

        /** Whether no shell may have [characteristic]: a shell's genus is whole and never below none. */
        fun troubles(characteristic: Int): Boolean = !(characteristic % 2 == 0 && characteristic <= 2)

        // The connected patches of [faces], joined through edges each holds, with the edges each meets others along.
        private fun patches(faces: Set<Face>, across: Map<Edge, List<Face>>): List<Patch> {
            val seen = LinkedHashSet<Face>()
            return faces.mapNotNull { seed ->
                if (!seen.add(seed)) return@mapNotNull null
                val patch = ArrayList<Face>().apply { add(seed) }
                val rim = LinkedHashSet<Edge>()
                var next = 0
                while (next < patch.size) {
                    patch[next++].edges.forEach { edge ->
                        across[edge].orEmpty().forEach { face ->
                            when {
                                face !in faces -> rim += edge
                                seen.add(face) -> patch += face
                            }
                        }
                    }
                }
                Patch(patch, rim)
            }
        }
    }
}
