package dittocad.render

import de.fabmax.kool.scene.MeshInstanceList
import de.fabmax.kool.scene.geometry.IndexedVertexList
import dittocad.kernel.mesh.BodyMesh
import dittocad.viewport.Scene

/** The lines a pack's list has room for as it is made; it grows as they are added. */
private const val PACK_LINES_AT_FIRST = 1024

/**
 * A body mesh's faces and lines as the GPU takes them, in slot 0: worked out once, on any thread, and copied in whole by
 * each batch or body drawn alone that holds the mesh, so the frames' thread finds no outline and writes no corner itself.
 */
class BodyPack internal constructor(internal val faces: IndexedVertexList<FaceCorner>, internal val lines: MeshInstanceList<LineCorner>) {
    internal companion object {
        /** [mesh]'s pack, worked out with [scratch]. */
        fun of(mesh: BodyMesh, scratch: OutlineScratch): BodyPack = BodyPack(
            IndexedVertexList(FaceCorner).apply { BodyGeometry.addFaces(this, mesh, 0) },
            MeshInstanceList(LineCorner, PACK_LINES_AT_FIRST).apply { BodyGeometry.addLines(this, mesh, scratch, 0) },
        )
    }
}

/** Where a view finds each body mesh's pack. */
interface BodyPacks {
    /** [mesh]'s pack: made on the calling thread where none was made for it beforehand. */
    fun of(mesh: BodyMesh): BodyPack
}

/** Packs made as they are asked for and not kept: a view on a thread of its own with nothing to make them ahead. */
class PacksMadeHere : BodyPacks {
    private val scratch = OutlineScratch()

    override fun of(mesh: BodyMesh): BodyPack = BodyPack.of(mesh, scratch)
}

/** The meshes a view uploads for [scene]'s bodies: each body's own, or the one it is a rigid move of. */
fun meshesDrawnFor(scene: Scene): List<BodyMesh> = scene.bodies.map { it.mesh.placed().source }
