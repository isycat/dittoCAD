package dittocad.viewport

import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.MeshCorners
import dittocad.kernel.mesh.xAt
import dittocad.kernel.mesh.yAt
import dittocad.kernel.mesh.zAt
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Faces of a mesh, each by its place [at] in the mesh it was bounded for, its [meshes] and its bounds packed as
 * outward-rounded single-precision floats, in a tree of their boxes, with each one's triangles' tree as made: kept by
 * the meshes after it that share its faces.
 */
internal class FaceLayer(
    val at: IntArray,
    val meshes: List<FaceMesh>,
    lows: DoubleArray,
    highs: DoubleArray,
    trees: Array<BoxTree?>? = null,
    treed: Work? = null,
) {
    val size: Int get() = meshes.size
    val tree = BoxTree(lows, highs).also { treed?.add(at.size) }

    // Each face's box packed in outward-rounded floats (24 bytes/face vs 104 bytes as Aabb objects).
    val faceLows = FloatArray(lows.size) { floatBelow(lows[it]) }
    val faceHighs = FloatArray(highs.size) { floatAbove(highs[it]) }

    // A large face's triangles in a tree of their own, made the first time a ray reaches the face; two threads at once
    // make the same, and either is kept.
    val triangleTrees: Array<BoxTree?> = trees ?: arrayOfNulls(meshes.size)

    // Each face by its triangles, the corners a face's mesh shares with the mesh it is kept from, found the first time a
    // mesh after this one looks for its faces here, then for every mesh after it.
    private val byTriangles: Lazy<Map<MeshCorners, Int>> = lazy {
        HashMap<MeshCorners, Int>(meshes.size * 2).also { all -> meshes.forEachIndexed { index, face -> all[face.triangles] = index } }
    }

    /** The face here that is [face], drawn by the same points and triangles; -1 where none is: its faces listed first, counted in [listed]. */
    fun entryOf(face: FaceMesh, listed: Work): Int {
        if (!byTriangles.isInitialized()) listed.add(meshes.size)
        return byTriangles.value[face.triangles]?.takeIf { meshes[it].positions === face.positions } ?: -1
    }
}

/**
 * A mesh's faces bounded, in [layers], each bounded for this mesh or one before it with its own tree: a layer made for a
 * mesh before has [placesOf] for it, where each of its entries' faces is in this mesh (-1 where it is gone); one made
 * for this mesh has null, its faces where its own [FaceLayer.at] says. A face is told by its entry: the first layer's,
 * then the next's, and so on. An edit step of a few faces of a large body bounds those few and makes a tree of them
 * alone, every other face kept in the tree it was in (a plate of 247 faces had every face listed and treed again at
 * each step of a chamfer's drag, 2026-11-24; the faces changed since the drag began, treed again at each step, PERF-16).
 */
internal class FacesMade(
    private val layers: List<FaceLayer>,
    private val placesOf: List<IntArray?> = layers.map { null },
    private val orderOf: IntArray? = null,
) {
    /** The layer bounded first, whose share of faces gone or come says when they are all treed again together. */
    val base: FaceLayer get() = layers.first()

    /** How many entries it has, those of faces gone among them. */
    val size: Int = layers.sumOf { it.size }

    /** The trees of the entries' boxes, each with the entry its first item is. */
    val trees: List<BoxTree> = layers.map { it.tree }
    val shifts: IntArray = IntArray(layers.size).also { shifts ->
        for (layer in 1 until layers.size) shifts[layer] = shifts[layer - 1] + layers[layer - 1].size
    }

    /** The deepest stack a search of [trees] needs. */
    val stackDepth: Int = trees.maxOf { it.stackDepth }

    /** How many face triangle trees are currently built across all layers. */
    val triangleTreesBuilt: Int get() = layers.sumOf { layer -> layer.triangleTrees.count { it != null } }

    /** Where in the mesh [entry]'s face is; -1 where it is gone. */
    fun placeOf(entry: Int): Int {
        val layer = layerOf(entry)
        val at = entry - shifts[layer]
        return placesOf[layer]?.get(at) ?: layers[layer].at[at]
    }

    /** [entry]'s face's mesh; null where it is gone. */
    fun meshOf(entry: Int): FaceMesh? {
        val layer = layerOf(entry)
        val at = entry - shifts[layer]
        return if ((placesOf[layer]?.get(at) ?: 0) < 0) null else layers[layer].meshes[at]
    }

    /** Where [entry]'s face is among the mesh's faces with points: the scene's order of faces. */
    fun orderOf(entry: Int): Int = orderOf?.get(placeOf(entry)) ?: entry

    /** The entry of [face], drawn by the same points and triangles and not gone; -1 where none is. */
    fun entryOf(face: FaceMesh, listed: Work): Int {
        for (layer in layers.indices) {
            val at = layers[layer].entryOf(face, listed)
            if (at >= 0 && (placesOf[layer]?.get(at) ?: 0) >= 0) return shifts[layer] + at
        }
        return -1
    }

    /** Copies [entry]'s packed face bounds into [destLows] and [destHighs] starting at [destAt]. */
    fun copyBounds(entry: Int, destLows: DoubleArray, destHighs: DoubleArray, destAt: Int) {
        val layerIndex = layerOf(entry)
        val layer = layers[layerIndex]
        val src = (entry - shifts[layerIndex]) * BoxTree.AXES
        for (axis in 0 until BoxTree.AXES) {
            destLows[destAt + axis] = layer.faceLows[src + axis].toDouble()
            destHighs[destAt + axis] = layer.faceHighs[src + axis].toDouble()
        }
    }

    /** How far along [ray] it enters [entry]'s face box, or infinity where it misses. */
    fun entryDistance(ray: Ray, entry: Int): Double {
        val layerIndex = layerOf(entry)
        val layer = layers[layerIndex]
        val src = (entry - shifts[layerIndex]) * BoxTree.AXES
        var near = ray.from
        var far = Double.POSITIVE_INFINITY
        for (axis in 0 until BoxTree.AXES) {
            val origin = ray.origin.axisValue(axis)
            val direction = ray.direction.axisValue(axis)
            val low = layer.faceLows[src + axis].toDouble()
            val high = layer.faceHighs[src + axis].toDouble()
            if (abs(direction) < PARALLEL) {
                if (origin < low || origin > high) return Double.POSITIVE_INFINITY
            } else {
                val a = (low - origin) / direction
                val b = (high - origin) / direction
                near = max(near, min(a, b))
                far = min(far, max(a, b))
                if (near > far) return Double.POSITIVE_INFINITY
            }
        }
        return near
    }

    /** The tree of [entry]'s face's triangles, where it has been made. */
    fun treeMade(entry: Int): BoxTree? = layerOf(entry).let { layers[it].triangleTrees[entry - shifts[it]] }

    /** Whether [entry]'s face has triangles enough for a tree of them and it is not made yet. */
    fun treeWanted(entry: Int): Boolean {
        val layerIndex = layerOf(entry)
        val layer = layers[layerIndex]
        val at = entry - shifts[layerIndex]
        return layer.triangleTrees[at] == null && layer.meshes[at].triangles.size / CORNERS > FEW
    }

    /** The tree of [entry]'s face's triangles, or null where it has too few for one to help; invokes [onBuilt] when newly made. */
    fun trianglesOf(entry: Int, work: Work, onBuilt: (() -> Unit)? = null): BoxTree? {
        val layerIndex = layerOf(entry)
        val layer = layers[layerIndex]
        val at = entry - shifts[layerIndex]
        val mesh = layer.meshes[at]
        if (mesh.triangles.size / CORNERS <= FEW) return null
        layer.triangleTrees[at]?.let { return it }
        // Each triangle's box written straight into the tree's numbers: a box and a list of its corners for each were
        // most of what bounding an edit's faces made (2026-11-24).
        val count = mesh.triangles.size / CORNERS
        val lows = DoubleArray(count * BoxTree.AXES) { Double.POSITIVE_INFINITY }
        val highs = DoubleArray(count * BoxTree.AXES) { Double.NEGATIVE_INFINITY }
        val points = mesh.positions
        for (t in 0 until count) {
            for (corner in 0 until CORNERS) widen(lows, highs, t * BoxTree.AXES, points, mesh.triangles[t * CORNERS + corner])
        }
        // Its triangles bounded, counted as the work it is.
        work.add(count)
        return BoxTree(lows, highs, BoxTree.TRIANGLE_LEAF).also {
            layer.triangleTrees[at] = it
            onBuilt?.invoke()
        }
    }

    // The layer [entry] is in: the last whose first entry is at or before it; few layers, so looked over in turn.
    private fun layerOf(entry: Int): Int {
        var layer = layers.size - 1
        while (shifts[layer] > entry) layer--
        return layer
    }

    companion object {
        /**
         * The faces of [faces], a mesh's, bounded from [donors], those of meshes before it: the donor with most of them
         * kept, each layer of it in its own tree, the faces come since bounded and treed in a layer of their own, [work]
         * counting their points and [treed] the boxes treed. A layer come is joined with the newest kept after the first
         * while that holds no more faces than it, so each holds more than the one after it and an edit step trees few
         * besides those it changed; all are in one tree again once more than a [CHANGED_SHARE]th of the first layer is
         * gone or come. Null where no donor shares a face with it.
         */
        fun from(faces: List<FaceMesh>, donors: List<FacesMade>, work: Work, listed: Work, treed: Work): FacesMade? {
            val shares = donors.map { donor -> faces.count { it.positions.isNotEmpty() && donor.entryOf(it, listed) >= 0 } }
            val best = shares.indices.maxByOrNull { shares[it] }?.takeIf { shares[it] > 0 } ?: return null
            val found = Found(faces, donors[best], listed)
            val placesOf = found.placesOf
            // The layers some face of this mesh is still in, the first always: those all gone from it are left.
            val kept = placesOf.indices.filter { it == 0 || placesOf[it].any { place -> place >= 0 } }.toMutableList()
            var come: List<Int> = found.come
            val gone = kept.sumOf { layer -> placesOf[layer].count { it < 0 } }
            if (gone + come.size > found.donor.base.size / CHANGED_SHARE) {
                return FacesMade(listOf(found.layer(faces.indices.filter { faces[it].positions.isNotEmpty() }, work, treed)))
            }
            while (come.isNotEmpty() && kept.size > 1 && placesOf[kept.last()].count { it >= 0 } <= come.size) {
                come = placesOf[kept.removeAt(kept.size - 1)].filter { it >= 0 } + come
            }
            val anew = come.takeIf { it.isNotEmpty() }?.let { found.layer(it.sorted(), work, treed) }
            val places: List<IntArray?> = kept.map { placesOf[it] } + if (anew != null) listOf(null) else emptyList()
            return FacesMade(kept.map { found.donor.layers[it] } + listOfNotNull(anew), places, orderOf(faces))
        }

        // Where each face with points is among them: the scene's order of faces.
        private fun orderOf(faces: List<FaceMesh>): IntArray {
            val orderOf = IntArray(faces.size)
            var order = 0
            faces.forEachIndexed { index, face -> if (face.positions.isNotEmpty()) orderOf[index] = order++ }
            return orderOf
        }
    }

    /** Each of [faces] found among [donor]'s entries: where each entry's face is in them, and those come since. */
    private class Found(val faces: List<FaceMesh>, val donor: FacesMade, listed: Work) {
        val placesOf = donor.layers.map { IntArray(it.size) { -1 } }

        // The donor's entry each face is, -1 for one come since.
        private val entryAt = IntArray(faces.size) { -1 }
        val come = ArrayList<Int>()

        init {
            faces.forEachIndexed { index, face ->
                if (face.positions.isEmpty()) return@forEachIndexed
                val entry = donor.entryOf(face, listed)
                val layer = if (entry >= 0) donor.layerOf(entry) else -1
                if (entry >= 0 && placesOf[layer][entry - donor.shifts[layer]] < 0) {
                    placesOf[layer][entry - donor.shifts[layer]] = index
                    entryAt[index] = entry
                } else {
                    come += index
                }
            }
        }

        /** The faces at [at] in one layer of their own, those found bounded as in the donor, the rest bounded anew. */
        fun layer(at: List<Int>, work: Work, treed: Work): FaceLayer {
            val lows = DoubleArray(at.size * BoxTree.AXES)
            val highs = DoubleArray(at.size * BoxTree.AXES)
            for (i in at.indices) {
                val faceIndex = at[i]
                val entry = entryAt[faceIndex]
                if (entry >= 0) {
                    donor.copyBounds(entry, lows, highs, i * BoxTree.AXES)
                } else {
                    val positions = faces[faceIndex].positions
                    work.add(positions.size)
                    boundsInto(positions, lows, highs, i * BoxTree.AXES)
                }
            }
            val trees = Array(at.size) { entryAt[at[it]].takeIf { entry -> entry >= 0 }?.let(donor::treeMade) }
            return FaceLayer(at.toIntArray(), at.map { faces[it] }, lows, highs, trees, treed)
        }
    }
}

/** Writes the box about [points] into [lows] and [highs] starting at [at], with no [dittocad.kernel.math.Aabb] made. */
internal fun boundsInto(points: List<Vec3>, lows: DoubleArray, highs: DoubleArray, at: Int) {
    var lowX = Double.POSITIVE_INFINITY
    var lowY = Double.POSITIVE_INFINITY
    var lowZ = Double.POSITIVE_INFINITY
    var highX = Double.NEGATIVE_INFINITY
    var highY = Double.NEGATIVE_INFINITY
    var highZ = Double.NEGATIVE_INFINITY
    require(points.isNotEmpty()) { "no points to bound" }
    for (index in points.indices) {
        val x = points.xAt(index)
        val y = points.yAt(index)
        val z = points.zAt(index)
        lowX = minOf(lowX, x)
        lowY = minOf(lowY, y)
        lowZ = minOf(lowZ, z)
        highX = maxOf(highX, x)
        highY = maxOf(highY, y)
        highZ = maxOf(highZ, z)
    }
    lows[at] = lowX
    lows[at + 1] = lowY
    lows[at + 2] = lowZ
    highs[at] = highX
    highs[at + 1] = highY
    highs[at + 2] = highZ
}

/** Box [at] of [lows] and [highs], three numbers each, widened to hold [point]. */
private fun widen(lows: DoubleArray, highs: DoubleArray, at: Int, points: List<Vec3>, point: Int) {
    val x = points.xAt(point)
    val y = points.yAt(point)
    val z = points.zAt(point)
    lows[at] = min(lows[at], x)
    lows[at + 1] = min(lows[at + 1], y)
    lows[at + 2] = min(lows[at + 2], z)
    highs[at] = max(highs[at], x)
    highs[at + 1] = max(highs[at + 1], y)
    highs[at + 2] = max(highs[at + 2], z)
}

private fun Vec3.axisValue(axis: Int): Double = when (axis) {
    0 -> x
    1 -> y
    else -> z
}

// The share of a face layer that may be gone or come before a mesh's faces are put in one tree again.
private const val CHANGED_SHARE = 4

// Corners of a triangle.
private const val CORNERS = 3

// Faces of no more triangles than this are tested triangle by triangle: a tree would cost more than it saves.
private const val FEW = 32

// Rays parallel to a box's sides, to within this, enter it only from within its slab.
private const val PARALLEL = 1e-12
