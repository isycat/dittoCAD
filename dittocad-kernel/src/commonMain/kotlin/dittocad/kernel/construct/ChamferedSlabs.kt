package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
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
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val moved = body.facesCalled(face).singleOrNull()?.takeIf { it.surface is Plane }
        val chamfers = moved?.let { rimChamfers(body, it, tolerance) } ?: return null
        val fine = tolerance.over(body)
        val size = evenWidth(chamfers, fine) ?: return null
        // The wall each chamfer ran along, and the name it goes back under there.
        val walls = chamfers.flatMap { chamfer ->
            val wallSide = if (face in chamfer.first) chamfer.second else chamfer.first
            wallSide.map { it to chamfer.faces.first() }
        }.toMap()
        val cut = Heals.deleteFaces(body, chamfers.flatMapTo(LinkedHashSet()) { it.faces }, tolerance).orNull()
            ?.let { sharp -> SweptVolumes.movedOrNull(sharp, face, distance, tolerance) }
            ?.let { slab -> cutAgain(slab, face, walls.keys, size, tolerance) }
        return cut?.let { named(it, walls) }?.takeIf { BodyCheck.soundSince(it, listOf(body), fine) }
    }

    /** The one width every chamfer of [chamfers] has both ways; null where they differ. */
    private fun evenWidth(chamfers: List<Chamfer>, fine: Tolerance): Double? {
        val size = chamfers.first().distances.first
        return size.takeIf { chamfers.all { chamfer -> chamfer.distances.toList().all { abs(it - size) <= fine.linear * EVEN } } }
    }

    /** [slab] with the edges between [face] and [walls] chamfered [size] under [CUT]; null where none is found or cut. */
    private fun cutAgain(slab: Body, face: FaceName, walls: Set<FaceName>, size: Double, tolerance: Tolerance): Body? {
        val edges = walls.flatMap { wall -> Blends.edgesBetween(slab, face, wall) }.distinct()
        return edges.takeIf { it.isNotEmpty() }?.let { Blends.chamfer(slab, it, size, CUT, tolerance).orNull() }
    }

    /**
     * [cut] with each face cut anew named for the chamfer of the wall it stands on in [walls]; null where one stands on
     * none. A chamfer the move parted, as a hole opening into the face parts it, goes on in pieces under its name.
     */
    private fun named(cut: Body, walls: Map<FaceName, FaceName>): Body? {
        val users = facesOfEdges(cut)
        val (fresh, kept) = cut.faces.partition { it.name.value.startsWith(CUT) }
        val owners = fresh.groupBy { new ->
            val wall = new.edges.flatMap { users.getValue(it) }.firstOrNull { it.name in walls } ?: return null
            walls.getValue(wall.name)
        }
        val named = owners.flatMap { (name, pieces) ->
            pieces.mapIndexed { index, new ->
                val piece = if (pieces.size == 1) name else FaceName("${name.value}#$index")
                Face(new.surface, new.forward, new.loops, piece, setOf(piece, name))
            }
        }
        return Body(kept + named, null)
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
