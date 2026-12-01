package dittocad.ui

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.model.document.BodyId
import dittocad.model.document.PartId
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.Nearest
import dittocad.viewport.Reach
import dittocad.viewport.Scene
import dittocad.viewport.movedBy
import dittocad.viewport.nearestBetween
import dittocad.viewport.placementOf
import kotlin.math.sqrt

/**
 * The least clearance between the two parts picked whole while the document is looked at whole, as drawn: from the
 * nearest point of one to the nearest of the other; null where fewer or more are picked, or they touch or overlap.
 */
internal fun Session.partClearance(): Nearest? {
    val (a, b) = partsToJoin() ?: return null
    return PartClearance.of(view.shown, a, b, view.drawing::bodiesOf)?.takeIf { it.distance > Tolerance.DEFAULT.linear }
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
 * (one entry, read and written on the interface thread alone). Only the two parts' faces are read, looked up by their
 * bodies, never found among the scene's. A pair of faces is measured only where their boxes lie nearer than the nearest
 * found so far, nearest boxes first, the other part's near ones found down a tree of its faces' boxes, so two parts far
 * apart measure one pair or a few. [measured] counts the pairs measured and [facesRead] the faces whose boxes were
 * read: work a test can count.
 */
internal object PartClearance {
    private var last: Pair<List<Any>, Nearest?>? = null

    var measured = 0
        private set

    var facesRead = 0
        private set

    /** The least distance between parts [a] and [b] as [scene] draws them, each part's bodies in it as [bodiesOf] gives them. */
    fun of(scene: Scene, a: PartId, b: PartId, bodiesOf: (PartId) -> Set<BodyId>): Nearest? {
        val key = listOf(scene, a, b)
        last?.takeIf { it.first == key }?.let { return it.second }
        val ones = boxed(scene, facesOf(scene, bodiesOf(a)))
        val others = boxed(scene, facesOf(scene, bodiesOf(b)))
        val best = nearest(scene, ones, others)
        last = key to best
        return best
    }

    // The faces [scene] draws of [bodies], each body's looked up by its id, in the scene's order.
    private fun facesOf(scene: Scene, bodies: Set<BodyId>): List<FaceKey> = bodies.flatMap { scene.facesOf(it.value) }.sortedBy(scene::idOf)

    /** The nearest points of [ones] and [others], each face with its box, nearest boxes first; null where either has none. */
    private fun nearest(scene: Scene, ones: List<Pair<FaceKey, Aabb>>, others: List<Pair<FaceKey, Aabb>>): Nearest? {
        val around = others.map { it.second }.reduceOrNull(Aabb::union) ?: return null
        val tree = BoxTree(others.map { it.second })
        var best: Nearest? = null
        for (one in ones.sortedBy { apart(it.second, around) }) {
            if (best != null && apart(one.second, around) >= best.distance) break
            val limit = best?.distance ?: Double.POSITIVE_INFINITY
            // A tree node's box holds its boxes, so it lies no farther than any of them: those it leaves out are past the limit.
            val near = tree.where { apart(one.second, it) < limit }.map { others[it] to apart(one.second, others[it].second) }
            for ((other, bound) in near.sortedBy { it.second }) {
                if (best != null && bound >= best.distance) break
                measured++
                // Each part's faces read through where it is placed.
                val found = nearestBetween(
                    Reach.placed(Reach.OfFace(one.first.face, scene.meshOf(one.first)), scene.placementOf(one.first.body)),
                    Reach.placed(Reach.OfFace(other.first.face, scene.meshOf(other.first)), scene.placementOf(other.first.body)),
                    Session.CHORD_TOLERANCE,
                )
                if (best == null || found.distance < best.distance) best = found
            }
        }
        return best
    }

    /** Each of [faces] with the box round its mesh as [scene] draws it; a face without a mesh is left out. */
    private fun boxed(scene: Scene, faces: List<FaceKey>): List<Pair<FaceKey, Aabb>> = faces.mapNotNull { key ->
        facesRead++
        scene.meshOf(key)?.box?.let { box -> key to (scene.placementOf(key.body)?.let(box::movedBy) ?: box) }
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
