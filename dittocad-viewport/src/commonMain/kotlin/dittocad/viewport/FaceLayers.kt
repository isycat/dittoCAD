package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import kotlin.math.max
import kotlin.math.min

/**
 * Faces of a mesh, each by its place [at] in the mesh it was bounded for, its [meshes] and its [bounds], in a tree of
 * their boxes, with each one's triangles' tree as made: kept by the meshes after it that share its faces.
 */
internal class FaceLayer(val at: IntArray, val meshes: List<FaceMesh>, val bounds: List<Aabb>, trees: Array<BoxTree?>? = null) {
    val size: Int get() = meshes.size
    val tree = BoxTree(bounds)

    // A large face's triangles in a tree of their own, made the first time a ray reaches the face; two threads at once
    // make the same, and either is kept.
    val triangleTrees: Array<BoxTree?> = trees ?: arrayOfNulls(meshes.size)

    // Each face by its triangles, the array a face's mesh shares with the mesh it is kept from, found the first time a
    // mesh after this one looks for its faces here, then for every mesh after it.
    private val byTriangles: Map<IntArray, Int> by lazy {
        HashMap<IntArray, Int>(meshes.size * 2).also { all -> meshes.forEachIndexed { index, face -> all[face.triangles] = index } }
    }

    /** The face here that is [face], drawn by the same points and triangles; -1 where none is. */
    fun entryOf(face: FaceMesh): Int = byTriangles[face.triangles]?.takeIf { meshes[it].positions === face.positions } ?: -1
}

/**
 * A mesh's faces bounded: those of [base], bounded for a mesh before it, each where [placeOf] says it is in this mesh
 * (-1 where it is gone), and those [come] since, in a small tree of their own; or [base] alone, bounded for this mesh,
 * with [placeOf] null. A face is told by its entry: the base's first, then those come. An edit of a few faces of a
 * large body bounds those few and makes a tree of them alone (a plate of 247 faces had every face listed and treed
 * again at each step of a chamfer's drag, 2026-11-24).
 */
internal class FacesMade(
    val base: FaceLayer,
    private val placeOf: IntArray? = null,
    private val orderOf: IntArray? = null,
    private val come: FaceLayer? = null,
) {
    /** How many entries it has, those of faces gone among them. */
    val size: Int = base.size + (come?.size ?: 0)

    /** The trees of the entries' boxes, each with the entry its first item is. */
    val trees: List<BoxTree> = listOfNotNull(base.tree, come?.tree)
    val shifts: IntArray = intArrayOf(0, base.size)

    /** The deepest stack a search of [trees] needs. */
    val stackDepth: Int = trees.maxOf { it.stackDepth }

    /** Where in the mesh [entry]'s face is; -1 where it is gone. */
    fun placeOf(entry: Int): Int = when {
        entry < base.size -> placeOf?.get(entry) ?: base.at[entry]
        else -> checkNotNull(come).at[entry - base.size]
    }

    /** [entry]'s face's mesh; null where it is gone. */
    fun meshOf(entry: Int): FaceMesh? = when {
        entry >= base.size -> checkNotNull(come).meshes[entry - base.size]
        placeOf != null && placeOf[entry] < 0 -> null
        else -> base.meshes[entry]
    }

    /** Where [entry]'s face is among the mesh's faces with points: the scene's order of faces. */
    fun orderOf(entry: Int): Int = orderOf?.get(placeOf(entry)) ?: entry

    /** [entry]'s face's box. */
    fun boundsOf(entry: Int): Aabb = if (entry < base.size) base.bounds[entry] else checkNotNull(come).bounds[entry - base.size]

    /** The tree of [entry]'s face's triangles, where it has been made. */
    fun treeMade(entry: Int): BoxTree? = layerOf(entry).triangleTrees[atOf(entry)]

    /** The tree of [entry]'s face's triangles, or null where it has too few for one to help. */
    fun trianglesOf(entry: Int, work: Work): BoxTree? {
        val layer = layerOf(entry)
        val at = atOf(entry)
        val mesh = layer.meshes[at]
        if (mesh.triangles.size / CORNERS <= FEW) return null
        layer.triangleTrees[at]?.let { return it }
        // Each triangle's box written straight into the tree's numbers: a box and a list of its corners for each were
        // most of what bounding an edit's faces made (2026-11-24).
        val count = mesh.triangles.size / CORNERS
        val lows = DoubleArray(count * BoxTree.AXES) { Double.POSITIVE_INFINITY }
        val highs = DoubleArray(count * BoxTree.AXES) { Double.NEGATIVE_INFINITY }
        for (t in 0 until count) {
            for (corner in 0 until CORNERS) {
                widen(lows, highs, t * BoxTree.AXES, mesh.positions[mesh.triangles[t * CORNERS + corner]])
            }
        }
        // Its triangles bounded, counted as the work it is.
        work.add(count)
        return BoxTree(lows, highs).also { layer.triangleTrees[at] = it }
    }

    // The layer [entry] is in, and where in it: two answers, never a pair, asked for each face a ray reaches.
    private fun layerOf(entry: Int): FaceLayer = if (entry < base.size) base else checkNotNull(come)

    private fun atOf(entry: Int): Int = if (entry < base.size) entry else entry - base.size

    companion object {
        /**
         * The faces of [faces], a mesh's, bounded from [bases], those of meshes before it: the base with most of them
         * kept, the rest bounded anew, [work] counting their points; all in one tree again once more than a
         * [CHANGED_SHARE]th of the base is gone or come. Null where no base shares a face with it.
         */
        fun from(faces: List<FaceMesh>, bases: List<FaceLayer>, work: Work): FacesMade? {
            var best: FaceLayer? = null
            var most = 0
            for (base in bases) {
                val shared = faces.count { it.positions.isNotEmpty() && base.entryOf(it) >= 0 }
                if (shared > most) {
                    best = base
                    most = shared
                }
            }
            val base = best ?: return null
            val placeOf = IntArray(base.size) { -1 }
            val come = ArrayList<Int>()
            faces.forEachIndexed { index, face ->
                if (face.positions.isEmpty()) return@forEachIndexed
                val entry = base.entryOf(face)
                if (entry >= 0 && placeOf[entry] < 0) placeOf[entry] = index else come += index
            }
            val gone = placeOf.count { it < 0 }
            if (gone + come.size > base.size / CHANGED_SHARE) return whole(faces, base, placeOf, work)
            val orderOf = IntArray(faces.size)
            var order = 0
            faces.forEachIndexed { index, face -> if (face.positions.isNotEmpty()) orderOf[index] = order++ }
            val layer = come.takeIf { it.isNotEmpty() }?.let { anew ->
                FaceLayer(
                    anew.toIntArray(),
                    anew.map { faces[it] },
                    anew.map { faces[it].positions.also { points -> work.add(points.size) }.let(::boundsOf) },
                )
            }
            return FacesMade(base, placeOf, orderOf, layer)
        }

        // All of [faces] in one tree, those [placeOf] finds in [base] bounded as there.
        private fun whole(faces: List<FaceMesh>, base: FaceLayer, placeOf: IntArray, work: Work): FacesMade {
            val entryAt = IntArray(faces.size) { -1 }
            placeOf.forEachIndexed { entry, at -> if (at >= 0) entryAt[at] = entry }
            val at = faces.indices.filter { faces[it].positions.isNotEmpty() }.toIntArray()
            val bounds = at.map { index ->
                entryAt[index].takeIf { it >= 0 }?.let { base.bounds[it] }
                    ?: faces[index].positions.also { work.add(it.size) }.let(::boundsOf)
            }
            val trees = Array(at.size) { entryAt[at[it]].takeIf { entry -> entry >= 0 }?.let { entry -> base.triangleTrees[entry] } }
            return FacesMade(FaceLayer(at, at.map { faces[it] }, bounds, trees))
        }
    }
}

/** The box about [points], found in one pass over them rather than one for each side. */
internal fun boundsOf(points: List<Vec3>): Aabb {
    // Plain numbers: a triple of them boxed each, for every face an edit bounds.
    var lowX = Double.POSITIVE_INFINITY
    var lowY = Double.POSITIVE_INFINITY
    var lowZ = Double.POSITIVE_INFINITY
    var highX = Double.NEGATIVE_INFINITY
    var highY = Double.NEGATIVE_INFINITY
    var highZ = Double.NEGATIVE_INFINITY
    require(points.isNotEmpty()) { "no points to bound" }
    for (point in points) {
        lowX = minOf(lowX, point.x)
        lowY = minOf(lowY, point.y)
        lowZ = minOf(lowZ, point.z)
        highX = maxOf(highX, point.x)
        highY = maxOf(highY, point.y)
        highZ = maxOf(highZ, point.z)
    }
    return Aabb(Vec3(lowX, lowY, lowZ), Vec3(highX, highY, highZ))
}

/** Box [at] of [lows] and [highs], three numbers each, widened to hold [point]. */
private fun widen(lows: DoubleArray, highs: DoubleArray, at: Int, point: Vec3) {
    lows[at] = min(lows[at], point.x)
    lows[at + 1] = min(lows[at + 1], point.y)
    lows[at + 2] = min(lows[at + 2], point.z)
    highs[at] = max(highs[at], point.x)
    highs[at + 1] = max(highs[at + 1], point.y)
    highs[at + 2] = max(highs[at + 2], point.z)
}

// The share of a face layer that may be gone or come before a mesh's faces are put in one tree again.
private const val CHANGED_SHARE = 4

// Corners of a triangle.
private const val CORNERS = 3

// Faces of no more triangles than this are tested triangle by triangle: a tree would cost more than it saves.
private const val FEW = 32
