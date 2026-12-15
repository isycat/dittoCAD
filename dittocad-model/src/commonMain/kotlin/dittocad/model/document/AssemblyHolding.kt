package dittocad.model.document

import kotlin.concurrent.Volatile

/**
 * The parts each assembly holds, in it or in an assembly inside it, however deep, each by its place among a document's
 * parts: the same for every document whose parts have the same ids and assemblies in the same order and whose
 * assemblies have the same parents, as each step of an edit of one part makes. Found once for those, never again for
 * each document such a step makes (558 parts, every part gone through at each step, 2026-11-24).
 */
internal class AssemblyHolding private constructor(
    private val partIds: Array<String>,
    private val partAssemblies: Array<String?>,
    private val assemblyIds: Array<String>,
    private val parents: Array<String?>,
    private val held: Map<String, IntArray>,
) {
    /** Whether [parts] and [assemblies] hold as those it was found for do: read through, nothing made. */
    fun holdsFor(parts: List<Part>, assemblies: List<Assembly>): Boolean {
        if (parts.size != partIds.size || assemblies.size != assemblyIds.size) return false
        for (at in parts.indices) {
            val part = parts[at]
            if (part.id.value != partIds[at] || part.assembly?.value != partAssemblies[at]) return false
        }
        for (at in assemblies.indices) {
            val assembly = assemblies[at]
            if (assembly.id.value != assemblyIds[at] || assembly.parent?.value != parents[at]) return false
        }
        return true
    }

    /** The parts of [parts] that [assembly] holds, in their order, read through [parts], never copied. */
    fun partsIn(assembly: AssemblyId, parts: List<Part>): List<Part> = held[assembly.value]?.let { Held(parts, it) } ?: emptyList()

    private class Held(private val parts: List<Part>, private val at: IntArray) : AbstractList<Part>() {
        override val size: Int get() = at.size

        override fun get(index: Int): Part = parts[at[index]]
    }

    companion object {
        // The holdings found last, the latest first: a few, for the documents an edit, its undo and its redo make.
        @Volatile
        private var kept: List<AssemblyHolding> = emptyList()

        private const val KEPT = 4

        /** The holding of [parts] in [assemblies]: one found before where it holds for them, else found now. */
        fun of(parts: List<Part>, assemblies: List<Assembly>): AssemblyHolding {
            val last = kept
            last.firstOrNull { it.holdsFor(parts, assemblies) }?.let { return it }
            return found(parts, assemblies).also { kept = (listOf(it) + last).take(KEPT) }
        }

        private fun found(parts: List<Part>, assemblies: List<Assembly>): AssemblyHolding {
            // By the ids' text, so no id is boxed for each part.
            val parentOf = LinkedHashMap<String, String?>(assemblies.size * 2)
            assemblies.forEach { parentOf[it.id.value] = it.parent?.value }
            val into = LinkedHashMap<String, ArrayList<Int>>(assemblies.size * 2)
            parts.forEachIndexed { index, part ->
                // Each assembly holding it, the nearest first; no further than there are assemblies, so a loop of parents ends.
                var at = part.assembly?.value
                var steps = 0
                while (at != null && steps++ <= assemblies.size) {
                    val held = into.getOrPut(at, ::ArrayList)
                    if (held.lastOrNull() != index) held += index
                    at = parentOf[at]
                }
            }
            return AssemblyHolding(
                Array(parts.size) { parts[it].id.value },
                Array(parts.size) { parts[it].assembly?.value },
                Array(assemblies.size) { assemblies[it].id.value },
                Array(assemblies.size) { assemblies[it].parent?.value },
                into.mapValues { (_, held) -> held.toIntArray() },
            )
        }
    }
}
