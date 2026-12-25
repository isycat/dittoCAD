package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.over
import kotlin.math.abs

/** The slots, full rounds and tubes a face moved or resized is part of, told by how their faces run on into each other. */
internal object Slots {
    /**
     * Whether [face] of [body] is the round bottom of a slot ([slotWalls]). Moved alone it no longer touches its walls,
     * and the corners round it meet nowhere; made another size as a fillet it cannot be, filling the whole way between
     * them (a NIST part's slot, report 405). It moves with them, the slot wider or narrower all round ([slotOf]).
     */
    fun slotRound(body: Body, face: FaceName, tolerance: Tolerance): Boolean =
        body.faceCalled(face)?.let { slotWalls(it, facesOfEdges(body), tolerance) } != null

    /**
     * The two flat walls of [round], where it is the round bottom or end of a slot, or a full round over a rib: a
     * cylinder or a cone whose faces beside it along its length are two flat walls that it runs into smoothly, facing
     * each other across its axis. A straight slot's walls are parallel; a drafted slot's lean apart as its round end,
     * half a cone, widens; a rib's drafted sides under a cylinder lean in, as a full round's ([Wedges.fullBetween]).
     * Null where [round] is no such face.
     */
    private fun slotWalls(round: Face, facesOf: Map<Edge, List<Face>>, tolerance: Tolerance): List<Face>? {
        val axis = when (val surface = round.surface) {
            is Cylinder -> surface.frame.z
            is Cone -> surface.frame.z
            else -> return null
        }
        val walls = round.edges.flatMap { edge ->
            facesOf.getValue(edge).filter { it !== round && it.surface is Plane && smoothAlong(edge, round, it, tolerance) }
        }.distinct()
        // Each wall's outward normal square to the axis, where it touches the round: the way across the axis it lies.
        val across = walls.fold(listOf<Face>()) { sides, wall ->
            // Pieces of one wall, as a boss across it leaves them, are one side.
            if (sides.any { coincident(it, wall, tolerance) }) sides else sides + wall
        }.map { wall ->
            val at = round.edges.first { it in wall.edges }.midpoint
            wall.normalAt(at).let { it - axis * (it dot axis) }.normalized()
        }
        // Parallel, or leaning in as a drafted rib's sides do under a round end that is a cylinder: a full round still.
        return walls.takeIf {
            across.size == 2 &&
                across.let { (a, b) -> (a cross b).length <= tolerance.angular || (round.surface is Cylinder && Wedges.fullBetween(a, b)) }
        }
    }

    /**
     * The slot whose round bottom or end [face] is: its walls, the pieces of each and of the round, and on along the
     * walls each other round of the slot between them, as a slot's two round ends, and the balls such rounds end on. The
     * fillets round the slot's rim and along its floor are no part of it: they run on into faces that stay, and are
     * rolled again by the move.
     */
    fun slotOf(body: Body, face: Face, tolerance: Tolerance): Set<FaceName> {
        val facesOf = facesOfEdges(body)
        val joined = { piece: Face ->
            val walls = slotWalls(piece, facesOf, tolerance)
            walls?.plus(ballsOf(piece, facesOf, tolerance)) ?: piece.edges.flatMap { edge ->
                facesOf.getValue(edge).filter { other ->
                    other !== piece && smoothAlong(edge, piece, other, tolerance) &&
                        (coincident(piece, other, tolerance) || slotWalls(other, facesOf, tolerance)?.contains(piece) == true)
                }
            }
        }
        val slot = generateSequence(setOf(face) to setOf(face)) { (known, fresh) ->
            (fresh.flatMap(joined).toSet() - known).takeIf { it.isNotEmpty() }?.let { (known + it) to it }
        }.last().first
        return slot.mapTo(LinkedHashSet()) { it.name } + FaceMoves.piecesOf(body, face, tolerance)
    }

    /** The balls the full round [round] ends on: as wide as it, about the middle of its end, they are the slot's end there. */
    private fun ballsOf(round: Face, facesOf: Map<Edge, List<Face>>, tolerance: Tolerance): List<Face> = round.edges.flatMap { edge ->
        val end = edge.curve as? Circle
        facesOf.getValue(edge).filter { other ->
            val ball = other.surface as? Sphere
            end != null && ball != null && ball.frame.origin.distanceTo(end.frame.origin) <= tolerance.linear &&
                sectionOf(round.surface, end, tolerance) && smoothAlong(edge, round, other, tolerance)
        }
    }

    /**
     * Whether [a] and [b] are pieces of one tube that run on into each other across [edge], one of its sections: a
     * circle of the tube's radius round where a straight's axis or a bend's middle circle passes, square to it. A wire
     * bent to shape is a tube of straights and bends, cylinders and tori; made thicker or thinner, it is so all along.
     */
    fun tube(edge: Edge, a: Face, b: Face, tolerance: Tolerance): Boolean {
        val section = edge.curve as? Circle ?: return false
        return sectionOf(a.surface, section, tolerance) && sectionOf(b.surface, section, tolerance) && smoothAlong(edge, a, b, tolerance)
    }

    /**
     * [pieces] of a tube, and with them each ball the tube ends in where a fillet runs round the foot of both, as of a
     * bead along a plate: the fillets go out with the tube, and could not if the ball stayed. A ball with no such fillet
     * is a face of its own, and stays.
     */
    fun withFootedBalls(body: Body, pieces: Set<FaceName>, tolerance: Tolerance): Set<FaceName> {
        val facesOf = facesOfEdges(body)
        val balls = body.facesCalledAny(pieces).flatMap { piece ->
            piece.edges.filter { footed(body, it, tolerance) }.flatMap { edge ->
                facesOf.getValue(edge).filter { it in ballsOf(piece, facesOf, tolerance) }
            }
        }
        return if (balls.isEmpty()) pieces else pieces + balls.map { it.name }
    }

    /** Whether two fillets that run on into each other pass an end of [edge], one along each of its two faces. */
    private fun footed(body: Body, edge: Edge, tolerance: Tolerance): Boolean {
        val sides = body.facesOn(edge)
        return listOf(edge.startVertex, edge.endVertex).any { corner ->
            val round = body.facesAt.getValue(corner).filter { it !in sides && it.surface !is Plane }
            round.size == 2 && round.all { Rounds.roundOf(body, it.name, tolerance) != null }
        }
    }

    /** Whether [circle] is a section of [surface], a cylinder or a torus: its radius, its centre on the tube's middle, square to it. */
    private fun sectionOf(surface: Surface, circle: Circle, tolerance: Tolerance): Boolean = when (surface) {
        is Cylinder -> {
            val out = (circle.frame.origin - surface.frame.origin).let { it - surface.frame.z * (it dot surface.frame.z) }
            abs(circle.radius - surface.radius) <= tolerance.linear && out.length <= tolerance.linear &&
                (circle.frame.z cross surface.frame.z).length <= tolerance.angular
        }
        is Torus -> {
            val from = circle.frame.origin - surface.frame.origin
            val along = from dot surface.frame.z
            val out = from - surface.frame.z * along
            // A circle about the torus's own axis, as a hole's rim the torus rounds, is no section of it.
            abs(circle.radius - surface.minor) <= tolerance.linear && abs(along) <= tolerance.linear &&
                abs(out.length - surface.major) <= tolerance.linear && out.length > tolerance.linear &&
                (circle.frame.z cross (surface.frame.z cross out).normalized()).length <= tolerance.angular
        }
        else -> false
    }
}
