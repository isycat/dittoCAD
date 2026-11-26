package dittocad.model.evaluation

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.Document
import dittocad.model.document.PartId

/**
 * What a part dragged, [moving], may snap to, worked out as the drag begins and kept for it, so each step of the drag
 * costs only what is near ([Snapping]) and finds what weighing every face of every part found, no more and no less:
 * - by bounds: the other parts, as placed when the drag began, in a tree of their boxes, so the parts near the part are
 *   found by going down it, not by looking at every part; a part placed anew since (one held to it by a joint) looked
 *   at where it is now; then of those, their volumes near by their own boxes;
 * - by class: of each body near, its faces that a joint can be inferred on, flat, round and ball, each kind in a tree
 *   of its own, grown by twice each face's [Face.spread]; a face of the part looks only in the trees of the kinds a fit
 *   is ever found between (flat: flat and round; round: round and flat; ball: ball), and only at faces whose boxes come
 *   near enough for any fit;
 * - deduped: a body's trees are made once, the first time the part comes near it, however many parts share the body
 *   (instances and copies of one part), and let go with the drag.
 */
class SnapScope(document: Document, private val bodiesOf: (PartId) -> Collection<Body>, val moving: PartId) {
    /** Another part as placed as the drag began: its place among the parts, placement, volumes, and the box round them. */
    private class Placed(val index: Int, val part: PartId, val at: Transform, val bodies: List<Body>) {
        val box: Aabb = bodies.map { Interference.placedBox(it.bounds, at) }.reduce(Aabb::union)
    }

    private val placed: List<Placed> = document.parts.withIndex().filter { it.value.id != moving }.mapNotNull { (index, part) ->
        bodiesOf(part.id).toList().takeIf { it.isNotEmpty() }?.let { Placed(index, part.id, Joining.placementOf(document, part.id), it) }
    }

    private val parts: BoxTree by lazy { BoxTree(placed.map { it.box }) }

    /** A body of another part near: its part, its place among the parts, the body, its place among the part's, and its placement. */
    internal class Near(val part: PartId, val partIndex: Int, val body: Body, val bodyIndex: Int, val at: Transform)

    private val placedByPart: Map<PartId, Placed> by lazy { placed.associateBy { it.part } }

    /**
     * The volumes of other parts whose boxes come within [reach] of [box], as [document] now places them, in the order of
     * the parts and their volumes: the parts near found by the tree of their boxes as the drag began, and any of
     * [placedSince], the parts that may have been placed anew since, looked at where they are now.
     */
    internal fun bodiesNear(document: Document, box: Aabb, reach: Double, placedSince: Collection<PartId>): List<Near> {
        if (placed.isEmpty()) return emptyList()
        val moved = placedSince.mapNotNull(placedByPart::get).filter { Joining.placementOf(document, it.part) != it.at }
        val elsewhere = moved.mapTo(HashSet()) { it.part }
        val unmoved = parts.overlapping(box, reach).map { placed[it] }.filter { it.part !in elsewhere }
        return (unmoved + moved).sortedBy { it.index }.flatMap { near ->
            val at = Joining.placementOf(document, near.part)
            near.bodies.withIndex().filter { Interference.placedBox(it.value.bounds, at).overlaps(box, reach) }
                .map { Near(near.part, near.index, it.value, it.index, at) }
        }
    }

    /** The kinds of face a joint is inferred on, and those a face of each kind can fit. */
    internal enum class Kind {
        FLAT,
        ROUND,
        BALL,
        ;

        val fits: List<Kind> get() = when (this) {
            FLAT -> listOf(FLAT, ROUND)
            ROUND -> listOf(ROUND, FLAT)
            BALL -> listOf(BALL)
        }

        companion object {
            fun of(face: Face): Kind? = when (face.surface) {
                is Plane -> FLAT
                is Cylinder -> ROUND
                is Sphere -> BALL
                else -> null
            }
        }
    }

    /** A body's faces of one kind, each with its place among the body's faces, and the tree of their boxes, each grown by twice its spread. */
    internal class Faces(val faces: List<Face>, val indices: IntArray) {
        val tree = BoxTree(faces.map { it.bounds.grown(2.0 * it.spread) })
        val widest: Double = faces.maxOfOrNull { it.spread } ?: 0.0
    }

    private val trees = HashMap<Body, Map<Kind, Faces>>()

    /** [body]'s faces by kind, in trees made the first time they are asked for, once for every part that shares it. */
    internal fun facesOf(body: Body): Map<Kind, Faces> = trees.getOrPut(body) {
        facesIndexed += body.faces.size
        body.faces.withIndex().groupBy { Kind.of(it.value) }.mapNotNull { (kind, faces) ->
            kind?.let { it to Faces(faces.map { face -> face.value }, faces.map { face -> face.index }.toIntArray()) }
        }.toMap()
    }

    /** How many faces were put in trees: each body's once a drag, however many parts share it. For tests. */
    var facesIndexed = 0
        private set
}
