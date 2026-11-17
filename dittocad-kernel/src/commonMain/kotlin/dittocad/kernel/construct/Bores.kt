package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * A flat face moved past the round holes it cuts into: the holes are filled, the face moved on the body without them,
 * and each hole bored again where it was. A hole lying across the move, its axis square to the face's normal, stays
 * where it is while the face goes, so a face pushed into one and pulled back out leaves it whole again, its notch in
 * the face closed, which the faces met anew one at a time do not come to.
 */
internal object Bores {
    /** A round hole: its [walls] on one cylinder, its [floors] flat across it, and the solid [tool] that bores it. */
    internal class Bore(val walls: List<Face>, val floors: List<Face>, val tool: Body, val prefix: String) {
        val faces: List<Face> get() = walls + floors
    }

    /** A body with the holes beside a face filled, to move the face on and bore them again. */
    class Filled internal constructor(internal val body: Body, private val bores: List<Bore>) {
        internal fun bored(moved: Body, tolerance: Tolerance): Body? = bored(moved, bores, tolerance)
    }

    /**
     * [body] with the holes across a move of [face] beside it filled, whatever the distance, so one made ready serves
     * every trial move of the face's range; null where the face is not flat, no hole lies across the move beside it,
     * the holes do not fill, or boring them again does not give the body back, each face under its name.
     */
    fun filled(body: Body, face: FaceName, tolerance: Tolerance): Filled? {
        val worked = tolerance.over(body)
        val moved = body.faces.singleOrNull { it.name == face }?.takeIf { it.surface is Plane }
        val bores = moved?.let { besides(body, it, worked) }?.takeIf { it.isNotEmpty() } ?: return null
        MoveWork.readied++
        val taken = bores.flatMapTo(HashSet()) { bore -> bore.faces.map { it.name } }
        val filled = Heals.deleteFaces(body, taken, tolerance).orNull()?.takeIf { alone(it, face, worked) }
        val again = filled?.let { bored(it, bores, tolerance) } ?: return null
        val volume = MassProperties.of(body).volume
        val had = body.faces.mapTo(HashSet()) { it.name }
        val named = again.faces.mapTo(HashSet()) { it.name } == had && again.faces.size == body.faces.size
        val filling = filled.faces.size == body.faces.size - taken.size
        val same = named && filling && abs(MassProperties.of(again).volume - volume) <= SAME * volume
        return if (same) Filled(filled, bores) else null
    }

    /**
     * [body] with [face] moved as [move] moves it on the body with the holes beside it [filled], the holes bored again;
     * null where they are not filled or [move] makes nothing.
     */
    fun moved(body: Body, filled: Filled?, tolerance: Tolerance, move: (Body) -> Body?): Body? {
        val had = body.faces.mapTo(HashSet()) { it.name }
        val made = filled?.let { move(it.body) }?.let { filled.bored(it, tolerance) }
        // A face that answers to no name the body had was made up where the filled holes left the faces round them to meet.
        val known = made?.takeIf { all -> all.faces.all { it.origins.any(had::contains) } }
        return known?.takeIf { BodyCheck.newFindings(it, listOf(body), tolerance.over(body)).isEmpty() }
    }

    /**
     * Whether [face] is a face of [filled] with no other face beside it in its own plane: two pieces of one face the
     * hole parted, brought to meet where it was, would move as one, and only the one was asked to.
     */
    private fun alone(filled: Body, face: FaceName, tolerance: Tolerance): Boolean {
        val moved = filled.faces.singleOrNull { it.name == face } ?: return false
        val (plane, users) = (moved.surface as Plane) to facesOfEdges(filled)
        return moved.edges.flatMap(users::getValue).none { other ->
            val beside = (other.surface as? Plane)?.takeIf { other !== moved }
            beside != null && (beside.frame.z cross plane.frame.z).length <= tolerance.angular &&
                abs((beside.frame.origin - plane.frame.origin) dot plane.frame.z) <= tolerance.linear
        }
    }

    /** The holes whose walls, or floors with the walls round them, stand beside [moved] with their axes square to its normal. */
    private fun besides(body: Body, moved: Face, tolerance: Tolerance): List<Bore> {
        val normal = moved.normalAt(moved.edges.first().midpoint)
        val users = facesOfEdges(body)
        val beside = moved.edges.flatMap(users::getValue).distinct()
        val round = beside.filter { it.surface is Plane && it !== moved }.flatMap { floor ->
            val walls = floor.edges.flatMap(users::getValue)
            walls.filter { wall -> (wall.surface as? Cylinder)?.let { floors(floor, it, tolerance) } ?: false }
        }
        val across = (beside + round).mapNotNull { wall ->
            (wall.surface as? Cylinder)?.takeIf { abs(it.frame.z dot normal) <= tolerance.angular && hollow(wall, it) }
        }.distinct()
        return across.mapIndexedNotNull { index, cylinder -> boreOf(body, cylinder, "$BORE$index", tolerance) }
    }

    /** Whether flat [floor] lies across [cylinder] and within it, as the floor of a hole on it does. */
    private fun floors(floor: Face, cylinder: Cylinder, tolerance: Tolerance): Boolean {
        val plane = floor.surface as? Plane
        return plane != null && (plane.frame.z cross cylinder.frame.z).length <= tolerance.angular &&
            floor.edges.all { edge -> (edge.midpoint - onAxis(cylinder, edge.midpoint)).length <= cylinder.radius + tolerance.linear }
    }

    /** Whether [wall], on [cylinder], is the inside of a hole: its outward normal points at the axis. */
    private fun hollow(wall: Face, cylinder: Cylinder): Boolean {
        val at = wall.edges.first().midpoint
        return ((onAxis(cylinder, at) - at) dot wall.normalAt(at)) > 0.0
    }

    private fun along(cylinder: Cylinder, at: Vec3): Double = (at - cylinder.frame.origin) dot cylinder.frame.z

    private fun onAxis(cylinder: Cylinder, at: Vec3): Vec3 = cylinder.frame.origin + cylinder.frame.z * along(cylinder, at)

    /** The hole of [body] on [cylinder]: every face on it, each flat face across it within it, and what bores them. */
    private fun boreOf(body: Body, cylinder: Cylinder, name: String, tolerance: Tolerance): Bore? {
        val users = facesOfEdges(body)
        val walls = body.faces.filter { it.surface == cylinder }
        val floors = walls.flatMap { wall -> wall.edges.flatMap(users::getValue) }.distinct().filter { floors(it, cylinder, tolerance) }
        val reach = (walls + floors).flatMap { part -> part.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) } }
            .map { along(cylinder, it) }
        val frame = Frame(cylinder.frame.origin + cylinder.frame.z * reach.min(), cylinder.frame.x, cylinder.frame.y)
        val tool = Solids.cylinder(cylinder.radius, reach.max() - reach.min(), name, frame, tolerance).orNull()
        return tool?.let { Bore(walls, floors, it, "$name.") }
    }

    /** [body] with each of [bores] cut from it, each tool's faces left under the names of the hole's own; null where one does not cut. */
    private fun bored(body: Body, bores: List<Bore>, tolerance: Tolerance): Body? = bores.fold(body) { left, bore ->
        val cut = Booleans.subtract(left, bore.tool, tolerance).orNull() ?: return null
        val (made, rest) = cut.faces.partition { piece -> piece.origins.any { it.value.startsWith(bore.prefix) } }
        val named = made.map { piece -> piece to (ownerOf(piece, bore) ?: return null) }
        val counts = named.groupingBy { it.second }.eachCount()
        val pieces = named.groupBy({ it.second }, { it.first }).flatMap { (owner, pieces) ->
            pieces.mapIndexed { index, piece ->
                val name = if (counts.getValue(owner) == 1) owner else FaceName("${owner.value}#$index")
                Face(piece.surface, piece.forward, piece.loops, name, setOf(name, owner))
            }
        }
        Body(rest + pieces, null)
    }

    /** The face of [bore] that [piece] of its tool is: the one of its kind the piece lies on, or the first of them. */
    private fun ownerOf(piece: Face, bore: Bore, tolerance: Tolerance = Tolerance.DEFAULT): FaceName? {
        val kind: List<Face> = if (piece.surface is Plane) bore.floors else bore.walls
        val at = piece.edges.first().midpoint
        return (kind.firstOrNull { it.locate(at, tolerance) != Containment.OUTSIDE } ?: kind.firstOrNull())?.name
    }

    /** What the tools' faces are named after. */
    private const val BORE = "bore~"

    /** How near, as a part of its volume, the body with its holes filled and bored again is the body it was. */
    private const val SAME = 1e-9
}
