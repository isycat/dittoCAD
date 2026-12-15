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
 * - by bounds: the other parts, as placed when the drag began, by their boxes kept from drag to drag
 *   ([PlacedPartBoxes]), so the parts near the part are found by going down them, not by looking at every part, and
 *   the drag begins without boxing any; a part placed anew since (one held to it by a joint) looked at where it is
 *   now; then of those, their volumes near by their own boxes;
 * - by class: of each body near, its faces that a joint can be inferred on, flat, round and ball, each kind in a tree
 *   of its own, grown by twice each face's [Face.spread]; a face of the part looks only in the trees of the kinds a fit
 *   is ever found between (flat: flat and round; round: round and flat; ball: ball), and only at faces whose boxes come
 *   near enough for any fit;
 * - deduped: a body's trees are made once, the first time the part comes near it, however many parts share the body
 *   (instances and copies of one part), and let go with the drag.
 */
class SnapScope(
    private val start: Document,
    bodiesOf: (PartId) -> Collection<Volume>,
    val moving: PartId,
    // The parts' boxes as [start] places them, kept from drag to drag ([PlacedPartBoxes]).
    private val boxes: PlacedPartBoxes = PlacedPartBoxes.of(start, bodiesOf),
) {
    /**
     * A body of another part near: its part, its place among the parts, its solid where it stands, its place among the
     * part's, and how that solid is placed: carried into its part, then where the part is placed.
     */
    internal class Near(val part: PartId, val partIndex: Int, val body: Body, val bodyIndex: Int, val at: Transform)

    /**
     * The volumes of other parts whose boxes come within [reach] of [box], as [document] now places them, in the order of
     * the parts and their volumes: the parts near found down the kept boxes as the drag began, and any of [placedSince],
     * the parts that may have been placed anew since, looked at where they are now.
     */
    @OptIn(RawPlacing::class)
    internal fun bodiesNear(document: Document, box: Aabb, reach: Double, placedSince: Collection<PartId>): List<Near> {
        val moved = placedSince.filter { it != moving }.mapNotNull { part ->
            boxes[part]?.takeIf { Joining.placementOf(document, part) != it.at }?.let { part to it }
        }
        val elsewhere = moved.mapTo(LinkedHashSet()) { it.first }
        val unmoved = ArrayList<Pair<PartId, PlacedPartBoxes.Entry>>()
        boxes.overlapping(box, reach) { part, entry -> if (part != moving && part !in elsewhere) unmoved += part to entry }
        return (unmoved + moved).map { (part, entry) -> Triple(part, start.partPlaces.getValue(part), entry) }.sortedBy { it.second }
            .flatMap { (part, index, entry) ->
                val at = Joining.placementOf(document, part)
                entry.bodies.withIndex().filter { Interference.placedBox(it.value.bounds, at).overlaps(box, reach) }
                    .map { Near(part, index, it.value.solid, it.index, it.value.own?.let(at::after) ?: at) }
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

    private val trees = LinkedHashMap<Body, Map<Kind, Faces>>()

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
