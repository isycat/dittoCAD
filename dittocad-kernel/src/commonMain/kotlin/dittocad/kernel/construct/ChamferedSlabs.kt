package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.boundsClearlyMoreThan
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withFaces
import kotlin.math.abs

/**
 * A flat face moved by the volume it sweeps ([SweptVolumes]) where the chamfers round its rim are all that keep its walls from
 * running on along the move: a block's foot chamfered all round, pushed up past a hole through the block. The chamfers
 * come off, the face goes by its slab, and they are cut again along the same walls at the width they had, under their
 * own names: a chamfer carried with its face keeps its width (owner, 2026-11-18). The hole the face reaches opens into
 * it, as it does where no chamfer is.
 */
internal object ChamferedSlabs {
    /**
     * [body] with [face] moved [distance] so; null where the face is not flat, no chamfer of one even width lies along
     * its rim, a chamfer does not come off, the face does not go by its slab without them, or they are not cut again
     * into a whole solid.
     */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? =
        body.facesCalled(face).singleOrNull()?.takeIf { it.surface is Plane }?.let {
            laidBack(body, face, tolerance, healed = true) { sharp -> SweptVolumes.movedOrNull(sharp, face, distance, tolerance) }
        }

    /**
     * [body] with the chamfers round [face]'s rim, all of one width, taken off, the sharp body [moved], and the chamfers cut
     * again along the same walls at that width under their own names; null where any step is not made. Each chamfer closes
     * back to its sharp edge, or where [healed] they come off together as faces healed over. Where [kept], the body the face
     * moved without them, does not read each as a chamfer still, or has a face the ride does not, they do not ride.
     */
    fun laidBack(
        body: Body,
        face: FaceName,
        tolerance: Tolerance,
        healed: Boolean = false,
        kept: Body? = null,
        moved: (Body) -> Body?,
    ): Body? {
        // A move without them that made faces of its own, as a step beside a nut's knurl, is not the move the sharp body
        // makes: the ride, which keeps every face that move has, is not made, and its Booleans are not begun.
        if (kept != null && madeFaces(body, kept)) return null
        val chamfers = body.facesCalled(face).singleOrNull()?.let { rimChamfers(body, it, tolerance) } ?: return null
        // A face read as a chamfer that the move leaves standing as something else, as a nut's flat beside one moved in, is none.
        if (kept != null && chamfers.any { chamfer -> chamfer.faces.any { other(kept, it, tolerance) } }) return null
        val fine = tolerance.over(body)
        val size = evenWidth(chamfers, fine) ?: return null
        // The wall each chamfer ran along, and the name it goes back under there.
        val walls = chamfers.flatMap { chamfer ->
            val wallSide = if (face in chamfer.first) chamfer.second else chamfer.first
            wallSide.map { it to chamfer.faces.first() }
        }.toMap()
        val sharp = if (healed) {
            Heals.deleteFaces(body, chamfers.flatMapTo(LinkedHashSet()) { it.faces }, tolerance).orNull()
        } else {
            closed(body, chamfers, tolerance)
        }
        val cut = sharp
            ?.let(moved)
            ?.let { slab -> cutAgain(slab, face, walls.keys, size, tolerance)?.let { slab to it } }
        return cut?.let { (slab, chamfered) ->
            named(chamfered, slab, walls)
        }?.takeIf { kept == null || keepsAll(kept, it) }?.takeIf { BodyCheck.soundSince(it, listOf(body), fine) }
    }

    /** Whether [kept] has a face under a name [body] has none of. */
    private fun madeFaces(body: Body, kept: Body): Boolean = kept.facesSince(body).any { body.faceCalled(it.name) == null }

    /** Whether [ridden] has every face [kept] has, as many times: a chamfer closed further than it is cut again loses some. */
    private fun keepsAll(kept: Body, ridden: Body): Boolean = kept.facesSince(ridden).mapTo(LinkedHashSet()) { it.name }.all { name ->
        ridden.facesCalled(name).size >= kept.facesCalled(name).size
    }

    /** Whether [name] stands in [body] with width across it, and is read there as no chamfer. */
    private fun other(body: Body, name: FaceName, tolerance: Tolerance): Boolean {
        val face = body.faceCalled(name) ?: return false
        val size = (face.bounds.max - face.bounds.min).length
        return face.boundsClearlyMoreThan(size * tolerance.linear) && ChamferMoves.stretchOf(body, name, tolerance) == null
    }

    /** [body] with each of [chamfers] closed back to the sharp edge it was cut from; null where one does not close. */
    private fun closed(body: Body, chamfers: List<Chamfer>, tolerance: Tolerance): Body? = chamfers.fold(body) { sharp, chamfer ->
        ChamferMoves.moved(sharp, chamfer, chamfer.closesAt, tolerance).orNull() ?: return null
    }

    /** The one width every chamfer of [chamfers] has both ways; null where they differ. */
    private fun evenWidth(chamfers: List<Chamfer>, fine: Tolerance): Double? {
        val size = chamfers.first().distances.first
        return size.takeIf { chamfers.all { chamfer -> chamfer.distances.toList().all { abs(it - size) <= fine.linear * EVEN } } }
    }

    /** [slab] with the edges between [face] and [walls] chamfered [size] under [CUT]; null where none is found or cut. */
    private fun cutAgain(slab: Body, face: FaceName, walls: Set<FaceName>, size: Double, tolerance: Tolerance): Body? {
        val edges = walls.flatMap { wall -> Blends.edgesBetween(slab, face, wall) }.distinct()
        return edges.takeIf { it.isNotEmpty() }?.let { Blends.chamferAll(slab, it, size, CUT, tolerance).orNull() }
    }

    /**
     * [cut] with each face cut anew named for the chamfer of the wall it stands on in [walls]; null where one stands on
     * none. A chamfer the move parted, as a hole opening into the face parts it, goes on in pieces under its name.
     */
    private fun named(cut: Body, slab: Body, walls: Map<FaceName, FaceName>): Body? {
        val fresh = cut.facesSince(slab).filter { it.name.value.startsWith(CUT) }
        val owners = fresh.groupBy { new ->
            val wall = new.edges.flatMap(cut::facesOn).firstOrNull { it.name in walls } ?: return null
            walls.getValue(wall.name)
        }
        val renamed = LinkedHashMap<Face, List<Face>>()
        owners.forEach { (name, pieces) ->
            pieces.forEachIndexed { index, new ->
                val piece = if (pieces.size == 1) name else FaceName("${name.value}#$index")
                renamed[new] = listOf(Face(new.surface, new.forward, new.loops, piece, setOf(piece, name)))
            }
        }
        return cut.withFaces(renamed)
    }

    /**
     * The chamfers along [moved]'s rim, each stretch read whole; null where none lies there, or a face beside the rim
     * that does not run on along the move is no chamfer.
     */
    private fun rimChamfers(body: Body, moved: Face, tolerance: Tolerance): List<Chamfer>? {
        val users = facesOfEdges(body)
        val beside = moved.edges.flatMap { users.getValue(it) }.filter { it !== moved }.distinct()
        val chamfers = beside.mapNotNull { ChamferMoves.stretchOf(body, it.name, tolerance) }
            .filter { moved.name in it.first || moved.name in it.second }
            .distinctBy { it.faces }
        return chamfers.ifEmpty { null }
    }

    /** What the faces cut anew are named after until each is named for the chamfer it was. */
    private const val CUT = "chamfer~"

    /** How many times the tolerance two widths may differ by and be the one width, as a file holds them. */
    private const val EVEN = 64.0
}
