package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.coincident
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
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
import kotlin.math.abs

/**
 * A flat face moved by the slab it sweeps: added to the body where the face goes out, cut from it where it goes in. The
 * slab's sides run on along the walls beside the face as they lie: straight up from the face where a wall runs on along
 * the move, as the walls of a block do and the bore of a hole through it, and leaning or curving with the wall where it
 * does not, as a spoke's sides meeting at its tip. Those walls only grow or shorten, and whatever else of the body the
 * slab meets is met as it stands. So a wall pushed in past a hole opens the hole into a notch, where the faces met anew
 * one at a time would have to cross, and a spoke's side moved past the centre its spokes meet at comes through it.
 */
internal object Slabs {
    /**
     * [body] with [face] moved [distance] along its outward normal, the face under its own name, in pieces where what
     * it met parts it; null where the face is not flat, a wall it is taken into ends short of where the face is taken
     * along it, the slab cannot be laid on its walls, or no whole solid is left.
     */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val moved = body.faces.singleOrNull { it.name == face }?.takeIf { it.surface is Plane } ?: return null
        val sweep = Sweep(body, moved, distance, tolerance.over(body))
        val prism = Prisms.of(moved, distance, SLAB, tolerance).orNull()?.takeUnless { pieced(body, moved, sweep.tolerance) }
        val slab = prism?.let { laid(sweep, it) }
        val walls = slab?.let { wallsOf(sweep, prism, it) } ?: return null
        val joined = if (sweep.out) Booleans.union(body, slab, tolerance) else Booleans.subtract(body, slab, tolerance)
        return joined.orNull()?.let { named(it, face, endOf(sweep.out), sweep.out) }
            ?.takeIf { walled(it, face, walls) && BodyCheck.newFindings(it, listOf(body), sweep.tolerance).isEmpty() }
    }

    /** [moved], a flat face of [body], swept [distance] along its outward normal: out of the body or into it. */
    private class Sweep(body: Body, moved: Face, distance: Double, val tolerance: Tolerance) {
        val out = distance > 0.0
        private val normal = moved.normalAt(moved.edges.first().midpoint)
        val shift = normal * distance

        /** The move's way as long as the body is wide: a wall runs on along it or not however short the move. */
        val far = normal * body.bounds.size.length

        /** Each edge of the face with the face beside it there. */
        val beside: List<Pair<Edge, Face>> = facesOfEdges(body).let { users ->
            moved.edges.flatMap { edge -> users.getValue(edge).filter { it !== moved }.map { edge to it } }
        }

        /** The side of [prism] that rises from [edge]: the one face holding the point halfway up from the edge's middle. */
        fun sideOf(prism: Body, edge: Edge): Face? = (edge.midpoint + shift * HALF).let { up ->
            prism.faces.singleOrNull { side ->
                side.name !in ENDS && abs(side.surface.signedDistance(up)) <= tolerance.linear &&
                    side.locate(up, tolerance) == Containment.INSIDE
            }
        }
    }

    /**
     * Whether a piece of [moved]'s own plane, facing its way, meets it at a corner, as a cross recess's flank either side
     * of its point: the two are one face to whoever picks it and go together ([carriedWith]), never one by its slab.
     */
    private fun pieced(body: Body, moved: Face, tolerance: Tolerance): Boolean {
        val outward = moved.normalAt(moved.edges.first().midpoint)
        val corners = moved.edges.flatMap { listOf(it.startVertex, it.endVertex) }.toSet()
        return body.faces.any { piece ->
            piece !== moved && piece.edges.any { it.startVertex in corners || it.endVertex in corners } &&
                coincident(piece, moved, tolerance) && (piece.normalAt(piece.edges.first().midpoint) dot outward) > 0.0
        }
    }

    /**
     * [prism], what the [sweep] makes with straight sides, with each side laid on the wall beside the edge it rises from
     * where that wall does not run on along the move: the prism itself where all of them do; null where a side is not
     * found or cannot be laid so. A side holds the slab on the wall's side of the wall's surface where it faces as the
     * wall does, and on its other side where it faces against it, as at the end of a hole the face is moved across.
     */
    private fun laid(sweep: Sweep, prism: Body): Body? {
        val leaning = sweep.beside.filterNot { (edge, wall) -> wall.surface.runsAlong(sweep.far, sweep.tolerance, edge.midpoint) }
        val onto = leaning.mapNotNull { (edge, wall) ->
            sweep.sideOf(prism, edge)?.let { side ->
                val held = (wall.normalAt(edge.midpoint) dot side.normalAt(edge.midpoint)) > 0.0
                side.name to (wall.surface to (wall.forward == held))
            }
        }
        return when {
            leaning.isEmpty() -> prism
            onto.size != leaning.size || onto.map { it.first }.toSet().size != onto.size -> null
            else -> outcomeOf { Resurfacing(prism, OntoWalls(onto.toMap()), sweep.tolerance).result() }.orNull()
                ?.takeIf { BodyCheck.findings(it, sweep.tolerance).isEmpty() }
        }
    }

    /**
     * The walls beside the face that the [sweep] takes it into, each reaching as far as the [slab]'s far end runs along
     * the side over that wall, found as it rose from the [prism]; null where one does not. A wall the face moves away
     * from is made longer by the slab, and is not asked how far it goes.
     */
    private fun wallsOf(sweep: Sweep, prism: Body, slab: Body): Set<FaceName>? {
        val end = slab.faces.singleOrNull { it.name == endOf(sweep.out) } ?: return null
        val taken = sweep.beside.filter { (edge, wall) -> into(wall, edge, sweep.shift) }
        return taken.takeIf {
            it.all { (edge, wall) ->
                val side = sweep.sideOf(prism, edge)?.let { named -> slab.faces.singleOrNull { it.name == named.name } } ?: return null
                reaches(wall, end.edges.filter { it in side.edges }, sweep.tolerance)
            }
        }?.mapTo(HashSet()) { it.second.name }
    }

    /** Whether [shift] carries [edge] into [wall], which lies to the left of its own use of the edge seen from outside. */
    private fun into(wall: Face, edge: Edge, shift: Vec3): Boolean {
        val use = wall.loops.flatMap { it.coedges }.first { it.edge === edge }
        val middle = (edge.start + edge.end) / 2
        val forth = edge.curve.derivative(middle) * (if (use.forward) 1.0 else -1.0)
        return ((wall.normalAt(edge.midpoint) cross forth) dot shift) > 0.0
    }

    /**
     * Whether [wall] goes on to the slab's far [edges] on it, all along them: an opening in a flat wall no end of it.
     * No slab is cut or added to find that the face has come to the end of a wall, which no longer bounds it there.
     */
    private fun reaches(wall: Face, edges: List<Edge>, tolerance: Tolerance): Boolean {
        val outer = wall.loops.maxBy { loop -> loop.coedges.map { it.edge.bounds }.reduce(Aabb::union).size.length }
        val whole = if (wall.surface is Plane) Face(wall.surface, wall.forward, listOf(outer), wall.name) else wall
        return edges.isNotEmpty() && edges.all { edge ->
            (1 until SAMPLES).all { step ->
                whole.locate(edge.curve.point(edge.start + (edge.end - edge.start) * step / SAMPLES), tolerance) == Containment.INSIDE
            }
        }
    }

    /** The slab's end away from the face: its top where the face goes [out], its bottom where it goes in. */
    private fun endOf(out: Boolean) = FaceName("$SLAB.${if (out) "top" else "bottom"}")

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

    private const val HALF = 0.5

    /** What the slab's own faces are named after. */
    private const val SLAB = "slab~"

    /** The slab's two ends, neither of them a side. */
    private val ENDS = setOf(endOf(true), endOf(false))
}
