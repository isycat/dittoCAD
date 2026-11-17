package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runsAlong
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over

/**
 * A flat face moved by the slab it sweeps: added to the body where the face goes out, cut from it where it goes in. It
 * holds where every face beside the moved one runs on along the move, as the walls of a block do and the bore of a
 * hole through it: those only grow or shorten, and whatever else of the body the slab meets is met as it stands. So a
 * wall pushed in past a hole opens the hole into a notch, where the faces met anew one at a time would have to cross.
 */
internal object Slabs {
    /**
     * [body] with [face] moved [distance] along its outward normal, the face under its own name, in pieces where what
     * it met parts it; null where the face is not flat, a face beside it does not run along the move or ends short of
     * where the face is taken along it, or no whole solid is left.
     */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val moved = body.faces.singleOrNull { it.name == face }?.takeIf { it.surface is Plane }
        val walls = moved?.let { wallsOf(body, it, distance, tolerance.over(body)) } ?: return null
        val out = distance > 0.0
        val joined = { slab: Body -> if (out) Booleans.union(body, slab, tolerance) else Booleans.subtract(body, slab, tolerance) }
        val made = Prisms.of(moved, distance, SLAB, tolerance).orNull()?.let(joined)?.orNull()
        return made?.let { named(it, face, FaceName("$SLAB.${if (out) "top" else "bottom"}"), out) }
            ?.takeIf { walled(it, face, walls) && BodyCheck.newFindings(it, listOf(body), tolerance.over(body)).isEmpty() }
    }

    /**
     * The faces beside [moved] that the move by [distance] takes it along, each as far as the face goes; null where
     * one does not go that far, or a face beside does not run on along the normal. A wall the face moves away from is
     * made longer by the slab, and is not asked how far it goes.
     */
    private fun wallsOf(body: Body, moved: Face, distance: Double, tolerance: Tolerance): Set<FaceName>? {
        val out = moved.normalAt(moved.edges.first().midpoint)
        val users = facesOfEdges(body)
        val beside = moved.edges.flatMap { edge -> users.getValue(edge).filter { it !== moved }.map { edge to it } }
        val far = out * body.bounds.size.length
        val along = beside.all { (edge, wall) -> wall.surface.runsAlong(far, tolerance, edge.midpoint) }
        val taken = beside.filter { (edge, wall) -> into(wall, edge, out * distance) }
        return taken.takeIf { along && it.all { (edge, wall) -> reaches(wall, edge, out * distance, tolerance) } }
            ?.mapTo(HashSet()) { it.second.name }
    }

    /** Whether [shift] carries [edge] into [wall], which lies to the left of its own use of the edge seen from outside. */
    private fun into(wall: Face, edge: Edge, shift: Vec3): Boolean {
        val use = wall.loops.flatMap { it.coedges }.first { it.edge === edge }
        val middle = (edge.start + edge.end) / 2
        val forth = edge.curve.derivative(middle) * (if (use.forward) 1.0 else -1.0)
        return ((wall.normalAt(edge.midpoint) cross forth) dot shift) > 0.0
    }

    /**
     * Whether [wall] goes on past [edge] carried by [shift] all along it, an opening in a flat wall no end of it: no
     * slab is cut or added to find that the face has come to the end of a wall, which no longer bounds it there.
     */
    private fun reaches(wall: Face, edge: Edge, shift: Vec3, tolerance: Tolerance): Boolean {
        val outer = wall.loops.maxBy { loop -> loop.coedges.map { it.edge.bounds }.reduce(Aabb::union).size.length }
        val whole = if (wall.surface is Plane) Face(wall.surface, wall.forward, listOf(outer), wall.name) else wall
        return (1 until SAMPLES).all { step ->
            val at = edge.curve.point(edge.start + (edge.end - edge.start) * step / SAMPLES) + shift
            whole.locate(at, tolerance) == Containment.INSIDE
        }
    }

    /**
     * [made] with the pieces of the slab's [end] under the name [face], each its own where there are several; null
     * where a side of the slab is left as a face of its own, which lies along no wall the face had, or none of the end
     * is left though the face went [out]. A face pushed in right through its body leaves none: the hole it floored is open.
     */
    private fun named(made: Body, face: FaceName, end: FaceName, out: Boolean): Body? {
        val (pieces, others) = made.faces.partition { end in it.origins }
        val rest = others.map { it.asItsWall() }
        if ((pieces.isEmpty() && out) || rest.any { it.name.value.startsWith(SLAB) }) return null
        val nameOf = { index: Int -> if (pieces.size == 1) face else FaceName("${face.value}#$index") }
        val named = pieces.mapIndexed { index, piece -> piece.named(nameOf(index), face) }
        return Body(rest + named, null)
    }

    /** Whether every one of [walls] still stands beside a piece of [face] in [made]: one the face has passed the end of bounds it no more. */
    private fun walled(made: Body, face: FaceName, walls: Set<FaceName>): Boolean {
        val users = facesOfEdges(made)
        val beside = made.faces.filter { face in it.origins }.flatMap { piece -> piece.edges.flatMap(users::getValue) }
            .flatMapTo(HashSet()) { it.origins }
        return beside.containsAll(walls)
    }

    /**
     * [this] under the name of the wall of the body it is, where a side of the slab ran on from that wall and the two
     * were made one face under the slab's name, as they are whenever that name comes first of the two: whether a
     * pocket's floor pushed through its plate opened the pocket or was refused went by what the pocket was called.
     */
    private fun Face.asItsWall(): Face {
        val (slabs, walls) = origins.partition { it.value.startsWith(SLAB) }
        val wall = walls.minOrNull()?.takeIf { name in slabs }
        return if (wall == null) this else Face(surface, forward, loops, wall, walls.toSet())
    }

    private fun Face.named(name: FaceName, whole: FaceName) = Face(surface, forward, loops, name, setOf(name, whole))

    /** How many stretches an edge is looked at in for whether its wall reaches as far as it is carried. */
    private const val SAMPLES = 8

    /** What the slab's own faces are named after. */
    private const val SLAB = "slab~"
}
