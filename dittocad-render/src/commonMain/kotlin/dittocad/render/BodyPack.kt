package dittocad.render

import de.fabmax.kool.scene.MeshInstanceList
import de.fabmax.kool.scene.geometry.IndexedVertexList
import dittocad.kernel.mesh.BodyMesh
import dittocad.viewport.Scene

/** The lines a list has room for as it is made; it grows as they are added. */
private const val PACK_LINES_AT_FIRST = 1024

/**
 * A body mesh's faces and lines as the GPU takes them, in slot 0, for a body drawn alone: worked out as it is drawn and
 * let go once the GPU holds it.
 */
class BodyPack internal constructor(internal val faces: IndexedVertexList<FaceCorner>, internal val lines: MeshInstanceList<LineCorner>) {
    internal companion object {
        fun of(mesh: BodyMesh, scratch: OutlineScratch): BodyPack {
            val faces = IndexedVertexList(FaceCorner).apply { BodyGeometry.addFaces(this, mesh, 0) }
            val lines = MeshInstanceList(LineCorner, PACK_LINES_AT_FIRST).apply { BodyGeometry.addLines(this, mesh, scratch, 0) }
            return BodyPack(faces, lines)
        }
    }
}

/** Where a body's corners and triangles lie in its batch's buffers: its first corner and index, and how many. */
internal class FaceRange(val vertexStart: Int, val vertices: Int, val indexStart: Int, val indices: Int)

/**
 * Where a body's corners, triangles and lines lie in its batch's buffers: its [faces], and the part of the batch's lines
 * it is in, its first line there and how many.
 */
internal class BodyRange(val faces: FaceRange, val part: Int, val lineStart: Int, val lines: Int) {
    val vertexStart: Int get() = faces.vertexStart
    val vertices: Int get() = faces.vertices
    val indexStart: Int get() = faces.indexStart
    val indices: Int get() = faces.indices
}

/**
 * A batch's meshes worked out as the GPU takes them, in order, each corner and line with its body's place among them,
 * which the batch's first slot is added to as it draws ([BatchInstance]): all corners in one list and the lines in lists
 * of at most [BodyPacks.mostLines] each, as many as one storage buffer culls ([LineCulling]). Made on any thread, so a
 * batch of many new meshes costs the frames' thread nothing but its upload, and held by nothing once the GPU has it.
 */
class BatchRun internal constructor(
    internal val meshes: List<BodyMesh>,
    internal val faces: IndexedVertexList<FaceCorner>,
    internal val lines: List<MeshInstanceList<LineCorner>>,
    internal val ranges: List<BodyRange>,
) {
    internal companion object {
        /** [meshes] worked out in order with [scratch], their lines in lists of at most [most]. */
        fun of(meshes: List<BodyMesh>, scratch: OutlineScratch, most: Int): BatchRun {
            val faces = IndexedVertexList(FaceCorner)
            val parts = mutableListOf(MeshInstanceList(LineCorner, PACK_LINES_AT_FIRST))
            // Each mesh's lines are worked out here first: whether they fit the part being filled is known only after.
            val own = MeshInstanceList(LineCorner, PACK_LINES_AT_FIRST)
            val ranges = meshes.mapIndexed { place, mesh ->
                val (vertexStart, indexStart) = faces.numVertices to faces.numIndices
                BodyGeometry.addFaces(faces, mesh, place)
                own.clear()
                BodyGeometry.addLines(own, mesh, scratch, place)
                if (parts.last().numInstances > 0 && parts.last().numInstances + own.numInstances > most) {
                    parts += MeshInstanceList(LineCorner, maxOf(1, own.numInstances))
                }
                val part = parts.last()
                val lineStart = part.numInstances
                part.addInstances(own.numInstances) { it.put(own.instanceData) }
                val inFaces = FaceRange(vertexStart, faces.numVertices - vertexStart, indexStart, faces.numIndices - indexStart)
                BodyRange(inFaces, parts.lastIndex, lineStart, own.numInstances)
            }
            return BatchRun(meshes, faces, parts, ranges)
        }
    }
}

/** Where a view finds the runs its batches are made of, and the packs of the bodies it draws alone. */
interface BodyPacks {
    /** The most lines a batch's run puts in one list, which one culler culls: as many as one storage buffer binds. */
    val mostLines: Int get() = MOST_LINES

    /** [mesh]'s pack, for a body drawn alone, worked out on the calling thread. */
    fun packOf(mesh: BodyMesh): BodyPack

    /** [meshes]' run, worked out in order on the calling thread. */
    fun runOf(meshes: List<BodyMesh>): BatchRun

    /** Runs made ahead most of whose meshes are among [meshes], each mesh for one alone: taken, for batches of them. */
    fun runsWithin(meshes: List<BodyMesh>): List<BatchRun> = emptyList()

    /** Of [meshes], those [runsWithin] would leave: what a batch would be made of on the calling thread. */
    fun outsideRuns(meshes: List<BodyMesh>): List<BodyMesh> = meshes
}

/** Runs and packs made as they are asked for: a view on a thread of its own with nothing to make them ahead. */
class PacksMadeHere(override val mostLines: Int = MOST_LINES) : BodyPacks {
    // What each works in is its own and let go once it is made: none kept at rest ([RunsAhead]).
    override fun packOf(mesh: BodyMesh): BodyPack = BodyPack.of(mesh, OutlineScratch())

    override fun runOf(meshes: List<BodyMesh>): BatchRun = BatchRun.of(meshes, OutlineScratch(), mostLines)
}

/** The meshes a view uploads for [scene]'s bodies: each body's own, or the one it is a rigid move of. */
fun meshesDrawnFor(scene: Scene): List<BodyMesh> = scene.bodies.map { it.mesh.placed().source }

/** The bytes one storage buffer binding may span: WebGPU's default `maxStorageBufferBindingSize`, 128 MiB. */
internal const val STORAGE_BINDING_BYTES: Long = 128L shl 20

/** The most lines one storage buffer binds. */
internal val MOST_LINES: Int = (STORAGE_BINDING_BYTES / LineCorner.structSize).toInt()
