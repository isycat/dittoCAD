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
        /**
         * [mesh]'s pack, worked out with [scratch]: its lists as long as what they hold, as a pack is kept as long as its
         * mesh is. Grown by doubling as they were filled, the RC buggy's held 263 MB of lines.
         */
        fun of(mesh: BodyMesh, scratch: OutlineScratch): BodyPack {
            val faces = IndexedVertexList(FaceCorner).apply { BodyGeometry.addFaces(this, mesh, 0) }
            val lines = MeshInstanceList(LineCorner, PACK_LINES_AT_FIRST).apply { BodyGeometry.addLines(this, mesh, scratch, 0) }
            faces.trimToSize()
            lines.trimToSize()
            return BodyPack(faces, lines)
        }
    }
}

/**
 * The packs of a batch's meshes joined into what the batch gives the GPU: all their corners in one list and their lines
 * in lists of at most [BodyPacks.mostLines] each, as many as one storage buffer culls ([LineCulling]), each corner and
 * line with its body's place among the meshes, which the batch's first slot is added to as it draws ([BatchInstance]).
 * Joined on any thread, so a batch of many new meshes costs the frames' thread nothing but its upload.
 */
class BatchRun internal constructor(
    internal val meshes: List<BodyMesh>,
    internal val faces: IndexedVertexList<FaceCorner>,
    internal val lines: List<MeshInstanceList<LineCorner>>,
) {
    internal companion object {
        /** [meshes]' packs, found in [packs], joined in order. */
        fun of(meshes: List<BodyMesh>, packs: BodyPacks): BatchRun {
            val packed = meshes.map(packs::of)
            val faces = IndexedVertexList(FaceCorner).apply {
                checkBufferSize(packed.sumOf { it.faces.numVertices })
                checkIndexSize(packed.sumOf { it.faces.numIndices })
                packed.forEachIndexed { place, pack -> addPacked(pack.faces, place) }
            }
            return BatchRun(meshes, faces, linesOf(packed, packs.mostLines))
        }

        /** [packed]'s lines in order, a list begun anew where the next pack's would take one past [most]. */
        private fun linesOf(packed: List<BodyPack>, most: Int): List<MeshInstanceList<LineCorner>> {
            val starts = mutableListOf(0)
            var count = 0
            packed.forEachIndexed { place, pack ->
                val adding = pack.lines.numInstances
                if (count > 0 && count + adding > most) starts += place.also { count = 0 }
                count += adding
            }
            return starts.mapIndexed { index, start ->
                val end = starts.getOrElse(index + 1) { packed.size }
                val size = (start until end).sumOf { packed[it].lines.numInstances }
                MeshInstanceList(LineCorner, maxOf(1, size)).apply {
                    for (place in start until end) addPacked(packed[place].lines, place)
                }
            }
        }
    }
}

/** Where a view finds each body mesh's pack, and the runs its batches are made of. */
interface BodyPacks {
    /** [mesh]'s pack: made on the calling thread where none was made for it beforehand. */
    fun of(mesh: BodyMesh): BodyPack

    /** The most lines a batch's run puts in one list, which one culler culls: as many as one storage buffer binds. */
    val mostLines: Int get() = MOST_LINES

    /** [meshes]' packs joined, in order, on the calling thread. */
    fun runOf(meshes: List<BodyMesh>): BatchRun = BatchRun.of(meshes, this)

    /** Runs joined ahead most of whose meshes are among [meshes], each mesh for one alone: taken, for batches of them. */
    fun runsWithin(meshes: List<BodyMesh>): List<BatchRun> = emptyList()

    /** Of [meshes], those [runsWithin] would leave: what a batch would be joined of on the calling thread. */
    fun outsideRuns(meshes: List<BodyMesh>): List<BodyMesh> = meshes
}

/** Packs made as they are asked for and not kept: a view on a thread of its own with nothing to make them ahead. */
class PacksMadeHere(override val mostLines: Int = MOST_LINES) : BodyPacks {
    private val scratch = OutlineScratch()

    override fun of(mesh: BodyMesh): BodyPack = BodyPack.of(mesh, scratch)
}

/** The meshes a view uploads for [scene]'s bodies: each body's own, or the one it is a rigid move of. */
fun meshesDrawnFor(scene: Scene): List<BodyMesh> = scene.bodies.map { it.mesh.placed().source }

/** The most lines one storage buffer binds, as WebGPU binds no more than 128 MiB of one by default. */
internal val MOST_LINES: Int = ((128L shl 20) / LineCorner.structSize).toInt()
