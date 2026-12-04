package dittocad.exchange.mesh

/**
 * Where meshes kept for later hold their numbers outside the app's memory, read back whole each time a writer asks: on
 * the desktop, files in the app's own folder. A mesh kept for Print waits there until a print asks for it, and the
 * memory it would hold meanwhile is free.
 */
interface MeshShelf {
    /** A mesh's numbers as kept: read back whole at each ask. */
    interface Shelved {
        /** Its points, three numbers each. */
        fun points(): DoubleArray

        /** Its corners, as [PackedCorners] keeps them. */
        fun corners(): ByteArray
    }

    /** Keeps [points], three numbers each, and [corners]; null where they cannot be kept, so the mesh holds them. */
    fun keep(points: DoubleArray, corners: ByteArray): Shelved?
}
