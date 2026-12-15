package dittocad.model.evaluation

import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import dittocad.model.document.Document
import dittocad.model.document.PartId

/**
 * Whether parts moving run into others, asked at each step of a motion ([Collider]): two parts collide where their
 * meshes cross deeper than twice the meshes' tolerance, at a point inside both exact bodies ([MeshCrossings]), or where
 * one lies wholly inside the other. A part touching another, resting on it or fitting round it is no collision.
 */
object Collisions {
    /** Each body's mesh, [of] the part it is in, made within [tolerance] millimetres of its faces; null where none is made. */
    class Meshes(val tolerance: Double, val of: (PartId, Body) -> BodyMesh?)

    /** The first pair of [document]'s parts, one of them [moving], that run into each other; pairs in [already] left out. */
    fun first(
        document: Document,
        bodiesOf: (PartId) -> Collection<Volume>,
        moving: Set<PartId>,
        meshes: Meshes,
        already: Set<Set<PartId>> = emptySet(),
    ): Pair<PartId, PartId>? = Collider(document, bodiesOf, meshes).first(document, moving, already)

    /** Every pair of [document]'s parts, one of them [of], that run into each other. */
    fun pairs(document: Document, bodiesOf: (PartId) -> Collection<Volume>, meshes: Meshes, of: Set<PartId>? = null): Set<Set<PartId>> =
        Collider(document, bodiesOf, meshes).pairs(document, of ?: document.parts.mapTo(LinkedHashSet()) { it.id })

    /** How many pairs of triangles have been compared for meshes crossing, and points asked whether they lie in a body: work, counted. */
    var trianglePairsAsked = 0L
        internal set
    var pointsAsked = 0L
        internal set

    /** How many boxes, parts', bodies' and triangles', have been tested against each other: work, counted. */
    var boxesTested = 0L
        internal set
}

/**
 * The parts of a motion and what is found of them once for it: the parts' boxes as the motion began, kept from motion to
 * motion ([PlacedPartBoxes]), and each mesh's triangles' boxes in a tree in its own body's frame. A step asks only about
 * the parts it moves: the parts near them are found down the kept boxes, their bodies near each other down their
 * meshes' trees, so a step's work grows with what is near what moves, never with the parts of the document. Made for one motion, from [start], its document as it began,
 * and let go with it: a part's place may change only by a step that names it among those [first] is asked of.
 */
class Collider(
    private val start: Document,
    private val bodiesOf: (PartId) -> Collection<Volume>,
    private val meshes: Collisions.Meshes,
    // The parts' boxes as [start] places them, kept from motion to motion ([PlacedPartBoxes]).
    private val boxes: PlacedPartBoxes = PlacedPartBoxes.of(start, bodiesOf),
) {
    /** [parts] in the document's order, each once. */
    fun inOrder(parts: Collection<PartId>): List<PartId> =
        parts.filter { it in start.partPlaces }.distinct().sortedBy(start.partPlaces::getValue)

    /** Tells it [parts] are placed anew, a step of the motion it was not asked about: they are no longer where it found them. */
    fun placing(parts: Collection<PartId>) {
        moved += parts
    }

    // Each part's box in its own frame, found the first time the part is asked of.
    private val own = LinkedHashMap<PartId, Aabb?>()

    private fun ownOf(part: PartId): Aabb? =
        own.getOrPut(part) { bodiesOf(part).takeIf { part in start.partPlaces }?.map { it.bounds }?.reduceOrNull(Aabb::union) }

    // Where a part was as the motion began.
    private fun began(part: PartId): Transform? = Joining.placementOf(start, part).takeIf { part in start.partPlaces }

    // The parts a step has moved: no longer where the kept boxes have them.
    private val moved = LinkedHashSet<PartId>()

    private val triangleTrees = LinkedHashMap<BodyMesh, MeshTree>()
    private val crossings = MeshCrossings(2 * meshes.tolerance)

    /** The first pair of [document]'s parts, one of them [moving], that run into each other, in the document's order; pairs in [already] left out. */
    fun first(document: Document, moving: Set<PartId>, already: Set<Set<PartId>> = emptySet()): Pair<PartId, PartId>? {
        moved += moving
        return inOrder(moving).firstNotNullOfOrNull { one ->
            near(document, one).filter { it != one && setOf(one, it) !in already }.firstOrNull { collide(document, one, it) }?.let {
                one to
                    it
            }
        }
    }

    /** Every pair of [document]'s parts, one of them [of], that run into each other. */
    fun pairs(document: Document, of: Set<PartId>): Set<Set<PartId>> {
        moved += of.filter { Joining.placementOf(document, it) != began(it) }
        return inOrder(of).flatMapTo(LinkedHashSet()) { one ->
            near(document, one).filter { it != one }.filter { collide(document, one, it) }.map { setOf(one, it) }
        }
    }

    /** The parts whose boxes, as [document] places them, meet [part]'s, in the document's order. */
    private fun near(document: Document, part: PartId): List<PartId> {
        val box = boxOf(document, part) ?: return emptyList()
        val found = LinkedHashSet<PartId>()
        Collisions.boxesTested += boxes.overlapping(box, 0.0) { part, _ -> if (part !in moved) found += part }
        moved.filter { other -> boxOf(document, other)?.overlaps(box) == true }.forEach(found::add)
        return inOrder(found)
    }

    private fun boxOf(document: Document, part: PartId): Aabb? = ownOf(part)?.let(Joining.placementOf(document, part)::placed)

    /** Whether [one] and [other], placed as [document] says, run into each other: their meshes cross, or one holds the other. */
    private fun collide(document: Document, one: PartId, other: PartId): Boolean {
        val (at, theirs) = Joining.placementOf(document, one) to Joining.placementOf(document, other)
        val into = theirs.inverse() after at
        return bodiesOf(one).any { mine ->
            val box = into.placed(mine.bounds)
            bodiesOf(other).any { theirs ->
                Collisions.boxesTested++
                theirs.bounds.overlaps(box) && standingInto(mine, into, theirs).let { carried ->
                    val (body, them) = mine.solid to theirs.solid
                    cross(one to body, carried, other to them) || holds(them, body, carried) || holds(body, them, carried.inverse())
                }
            }
        }
    }

    /** How [mine]'s solid, where it stands, is carried into where [theirs]'s stands, [into] carrying [mine]'s part into [theirs]'s. */
    @OptIn(RawPlacing::class)
    private fun standingInto(mine: Volume, into: Transform, theirs: Volume): Transform {
        val placed = mine.own?.let(into::after) ?: into
        return theirs.own?.let { it.inverse() after placed } ?: placed
    }

    /**
     * Whether [one]'s body's mesh, carried by [into] into [other]'s body's frame, crosses that body's mesh, or a triangle
     * of either near the other lies inside the other body away from its boundary.
     */
    private fun cross(one: Pair<PartId, Body>, into: Transform, other: Pair<PartId, Body>): Boolean {
        val mine = meshes.of(one.first, one.second)?.let(::treeOf) ?: return false
        val theirs = meshes.of(other.first, other.second)?.let(::treeOf) ?: return false
        val back = into.inverse()
        val inBoth = { point: Vec3 -> inside(other.second, point) && inside(one.second, back.point(point)) }
        val pairs = ArrayList<Long>()
        Collisions.boxesTested +=
            mine.tree.overlapping(theirs.tree, 0.0, into) { a, b ->
                pairs += a.toLong() shl Int.SIZE_BITS or b.toLong()
                false
            }
        val (a, b) = { pair: Long -> (pair ushr Int.SIZE_BITS).toInt() } to { pair: Long -> pair.toInt() }
        if (pairs.any { crossings.cross(mine.triangle(a(it), into), theirs.triangle(b(it), Transform.IDENTITY), inBoth) }) return true
        // Faces lying flush along each other cross nowhere, and yet the volumes may overlap: a triangle near the other
        // mesh whose middle lies off every triangle of it near it is inside the other body or not, as its face there is.
        val mineInTheirs = pairs.groupBy(a, b).entries.any { (mineAt, near) ->
            val middle = mine.triangle(mineAt, into).middle
            near.none { crossings.within(middle, theirs.triangle(it, Transform.IDENTITY)) } && inside(other.second, middle)
        }
        return mineInTheirs || pairs.groupBy(b, a).entries.any { (theirsAt, near) ->
            val middle = theirs.triangle(theirsAt, Transform.IDENTITY).middle
            near.none { crossings.within(middle, mine.triangle(it, into)) } && inside(one.second, back.point(middle))
        }
    }

    /**
     * Whether [holder] holds [body], carried by [into] into its frame, wholly inside it, their meshes crossing nowhere: a
     * corner of [body] that lies off [holder]'s boundary is inside it or not, as the whole body is; one with every corner
     * on that boundary is not held.
     */
    private fun holds(holder: Body, body: Body, into: Transform): Boolean {
        if (!holder.bounds.contains(into.placed(body.bounds).min) || !holder.bounds.contains(into.placed(body.bounds).max)) return false
        return body.vertices.asSequence().map { where(holder, into.point(it.position)) }.firstOrNull { it != Containment.BOUNDARY } ==
            Containment.INSIDE
    }

    private fun treeOf(mesh: BodyMesh): MeshTree = triangleTrees.getOrPut(mesh) { MeshTree(mesh) }

    private fun inside(body: Body, point: Vec3): Boolean = body.bounds.contains(point) && where(body, point) == Containment.INSIDE

    // A point the kernel cannot place (every ray grazing) is on the boundary: it says neither way.
    @Suppress("SwallowedException", "TooGenericExceptionCaught")
    private fun where(body: Body, point: Vec3): Containment = try {
        Collisions.pointsAsked++
        body.locate(point, Tolerance.DEFAULT)
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        Containment.BOUNDARY
    }
}

/** A mesh's triangles, each with the face mesh and corner it starts at, their boxes in a tree in the mesh's own frame. */
internal class MeshTree(private val mesh: BodyMesh) {
    private val faceOf: IntArray
    private val firstOf: IntArray
    val tree: BoxTree

    init {
        val count = mesh.faces.sumOf { it.triangles.size / CORNERS }
        faceOf = IntArray(count)
        firstOf = IntArray(count)
        var at = 0
        mesh.faces.forEachIndexed { face, faceMesh ->
            for (first in faceMesh.triangles.indices step CORNERS) {
                faceOf[at] = face
                firstOf[at] = first
                at++
            }
        }
        tree = BoxTree(List(count) { Aabb.of(corners(it, Transform.IDENTITY)) })
    }

    /** Triangle [index]'s corners, placed by [at]. */
    fun corners(index: Int, at: Transform): List<Vec3> = mesh.faces[faceOf[index]].let { face ->
        (0 until CORNERS).map { at.point(face.positions[face.triangles[firstOf[index] + it]]) }
    }

    fun triangle(index: Int, at: Transform): MeshCrossings.Triangle = MeshCrossings.Triangle(corners(index, at))

    private companion object {
        const val CORNERS = 3
    }
}
