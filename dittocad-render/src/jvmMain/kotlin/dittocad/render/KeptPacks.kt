package dittocad.render

import dittocad.kernel.mesh.BodyMesh
import java.util.WeakHashMap

/**
 * Each body mesh's pack, kept for as long as the mesh is: made ahead on other threads ([prepare]) so the frames' thread
 * only copies them, or on the frames' thread where a mesh it draws was not prepared, which [madeOnUse] counts.
 */
class KeptPacks : BodyPacks {
    private val kept = WeakHashMap<BodyMesh, BodyPack>()
    private val scratch = ThreadLocal.withInitial { OutlineScratch() }

    /** How many packs were made as they were asked for, by a view drawing a mesh none was prepared for. */
    @Volatile var madeOnUse = 0
        private set

    override fun of(mesh: BodyMesh): BodyPack = synchronized(kept) { kept[mesh] } ?: made(mesh).also {
        synchronized(kept) { madeOnUse++ }
    }

    /** Whether [mesh]'s pack is made. */
    fun has(mesh: BodyMesh): Boolean = synchronized(kept) { mesh in kept }

    /** Makes [mesh]'s pack on the calling thread, where it is not made yet. */
    fun prepare(mesh: BodyMesh) {
        if (!has(mesh)) made(mesh)
    }

    private fun made(mesh: BodyMesh): BodyPack = BodyPack.of(mesh, scratch.get()).also { synchronized(kept) { kept[mesh] = it } }
}
