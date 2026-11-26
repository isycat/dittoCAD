package dittocad.render

import de.fabmax.kool.scene.Mesh
import de.fabmax.kool.scene.MeshInstanceList
import de.fabmax.kool.scene.Node
import de.fabmax.kool.scene.geometry.IndexedVertexList
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap

private const val INDEX_BYTES = 4L
private const val BYTES_IN_MB = 1L shl 20

/**
 * The geometry the app's views and kept packs hold in memory for the GPU, counted by what holds it: each view's meshes
 * by name, and each [KeptPacks]' packs; every list counted once however many draws share it. What the GPU was given is
 * held here too unless let go, so this tells where the process's direct memory goes.
 */
object HeldGeometry {
    private val views = Collections.synchronizedMap(WeakHashMap<ModelView, String>())
    private val kept = Collections.synchronizedMap(WeakHashMap<KeptPacks, Boolean>())

    internal fun view(view: ModelView, kind: String) {
        views[view] = kind
    }

    internal fun packs(packs: KeptPacks) {
        kept[packs] = true
    }

    /** Bytes held, by what holds them, largest first: a view's kind and mesh name, or the packs kept. */
    fun held(): Map<String, Long> {
        val counted = IdentityHashMap<Any, Boolean>()
        val by = HashMap<String, Long>()
        fun count(key: String, list: Any?, bytes: () -> Long) {
            if (list == null || counted.put(list, true) != null) return
            by.merge(key, bytes(), Long::plus)
        }
        fun walk(kind: String, node: Node) {
            if (node is Mesh<*>) {
                count("$kind ${node.name}", node.geometry) { bytesOf(node.geometry) }
                count("$kind ${node.name} instances", node.instances) { node.instances?.let(::bytesOf) ?: 0L }
            }
            node.children.toList().forEach { walk(kind, it) }
        }
        synchronized(views) { views.entries.toList() }.forEach { (view, kind) -> runCatching { view.roots.forEach { walk(kind, it) } } }
        synchronized(kept) { kept.keys.toList() }.forEach { packs ->
            packs.held().forEach { pack ->
                count("packs kept, faces", pack.faces) { bytesOf(pack.faces) }
                count("packs kept, lines", pack.lines) { bytesOf(pack.lines) }
            }
        }
        return by.filterValues { it > 0 }.entries.sortedByDescending { it.value }.associate { it.key to it.value }
    }

    /** [held] in words, the largest few, or null where nothing is held. */
    fun said(most: Int = 8): String? = held().entries.take(most).takeIf { it.isNotEmpty() }
        ?.joinToString { (what, bytes) -> "$what ${bytes / BYTES_IN_MB} MB" }

    private fun bytesOf(list: IndexedVertexList<*>): Long = list.vertexData.buffer.capacity.toLong() + list.indices.capacity * INDEX_BYTES

    private fun bytesOf(list: MeshInstanceList<*>): Long = list.instanceData.buffer.capacity.toLong()
}
