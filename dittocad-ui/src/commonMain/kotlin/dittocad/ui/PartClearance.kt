package dittocad.ui

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.model.document.PartId
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.Nearest
import dittocad.viewport.Reach
import dittocad.viewport.Scene
import dittocad.viewport.nearestBetween
import kotlin.math.sqrt

/**
 * The least clearance between the two parts picked whole while the document is looked at whole, as drawn: from the
 * nearest point of one to the nearest of the other; null where fewer or more are picked, or they touch or overlap.
 */
internal fun Session.partClearance(): Nearest? {
    val (a, b) = partsToJoin() ?: return null
    return PartClearance.of(view.shown, a, b) { view.drawing.partOf(it) }?.takeIf { it.distance > Tolerance.DEFAULT.linear }
}

/** [partClearance] in words: the distance, within the meshes' tolerance where it was found on them. */
internal fun Session.partClearanceText(): String? = partClearance()?.let { found ->
    if (found.exact) {
        Units.onModel.length(found.distance)
    } else {
        "${Units.onModel.length(found.distance)} ± ${Units.onModel.length(Session.CHORD_TOLERANCE)}"
    }
}

/** [partClearance] drawn from one part to the other. */
internal fun Session.partClearanceShown(): List<Annotation> =
    partClearance()?.let { found -> listOf(Annotation.Span(found.from, found.to, null, checkNotNull(partClearanceText()))) }.orEmpty()

/**
 * The least distance between two parts' faces as a scene draws them, kept for the scene and the parts last asked about
 * (one entry, read and written on the interface thread alone). A pair of faces is measured only where their boxes lie
 * nearer than the nearest found so far, nearest boxes first, so two parts far apart measure one pair or a few.
 * [measured] counts the pairs measured, the work a test can count.
 */
internal object PartClearance {
    private var last: Pair<List<Any>, Nearest?>? = null

    var measured = 0
        private set

    fun of(scene: Scene, a: PartId, b: PartId, partOf: (String) -> PartId): Nearest? {
        val key = listOf(scene, a, b)
        last?.takeIf { it.first == key }?.let { return it.second }
        val ones = boxed(scene, scene.faces.filter { partOf(it.body) == a })
        val others = boxed(scene, scene.faces.filter { partOf(it.body) == b })
        val best = nearest(scene, ones, others)
        last = key to best
        return best
    }

    /** The nearest points of [ones] and [others], each face with its box, nearest boxes first; null where either has none. */
    private fun nearest(scene: Scene, ones: List<Pair<FaceKey, Aabb>>, others: List<Pair<FaceKey, Aabb>>): Nearest? {
        val around = others.map { it.second }.reduceOrNull(Aabb::union) ?: return null
        var best: Nearest? = null
        for (one in ones.sortedBy { apart(it.second, around) }) {
            if (best != null && apart(one.second, around) >= best.distance) break
            val limit = best?.distance ?: Double.POSITIVE_INFINITY
            val near = others.map { it to apart(one.second, it.second) }.filter { it.second < limit }
            for ((other, bound) in near.sortedBy { it.second }) {
                if (best != null && bound >= best.distance) break
                measured++
                val found = nearestBetween(
                    Reach.OfFace(one.first.face, scene.meshOf(one.first)),
                    Reach.OfFace(other.first.face, scene.meshOf(other.first)),
                    Session.CHORD_TOLERANCE,
                )
                if (best == null || found.distance < best.distance) best = found
            }
        }
        return best
    }

    /** Each of [faces] with the box round its mesh as [scene] draws it; a face without a mesh is left out. */
    private fun boxed(scene: Scene, faces: List<FaceKey>): List<Pair<FaceKey, Aabb>> = faces.mapNotNull { key ->
        val points = scene.meshOf(key)?.positions?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        key to points.drop(1).fold(Aabb(points[0], points[0]), Aabb::including)
    }

    /** How far apart boxes [one] and [other] are at the least: nothing where they meet. */
    private fun apart(one: Aabb, other: Aabb): Double {
        fun gap(low: Double, high: Double, otherLow: Double, otherHigh: Double) = maxOf(0.0, otherLow - high, low - otherHigh)
        val x = gap(one.min.x, one.max.x, other.min.x, other.max.x)
        val y = gap(one.min.y, one.max.y, other.min.y, other.max.y)
        val z = gap(one.min.z, one.max.z, other.min.z, other.max.z)
        return sqrt(x * x + y * y + z * z)
    }
}
