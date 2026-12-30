package dittocad.kernel.construct

import dittocad.kernel.check.boundedArea
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runBack
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

// A corner can close during placement even when the move takes no input face down to zero radius.
internal val SurfaceMove.mayCloseInitially: Boolean
    get() = when (this) {
        is ShiftMove, is TurnMove, is DraftMove -> false
        is OffsetMove -> closing
        is PartedMove -> partsMayClose
        else -> true
    }

/**
 * The curved faces of [whole] this move closes up: those whose radius it takes to nothing, and with each a cone
 * that ends on it at its own widest, as a chamfer's turn round a rounded upright does: once the upright's fillet has
 * closed, nothing is left of the turn for the chamfer to go round.
 */
internal fun SurfaceMove.closedIn(whole: Body, tolerance: Tolerance): Set<Face> {
    if (!mayCloseInitially) return emptySet()
    val shut = if (this is Unrounding) shutIn(whole) else whole.faces.filter(::closesUp).toSet()
    if (shut.isEmpty()) return shut
    val users = whole.facesOf
    val candidates = if (this is Unrounding) {
        shut.flatMap { it.edges }.flatMap(whole::facesOn).distinct().sortedWith(whole.inBodyOrder)
    } else {
        whole.faces
    }
    val cones = candidates.filter { face ->
        val cone = face.surface as? Cone
        cone != null && face !in shut && run {
            val out = { p: Vec3 -> (p - cone.frame.origin).let { (it - cone.frame.z * (it dot cone.frame.z)).length } }
            val widest = face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.maxOf { out(it.position) }
            face.edges.any { edge ->
                val atWidest = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)
                    .all { abs(out(it) - widest) <= tolerance.linear }
                atWidest && users.getValue(edge).any { it in shut && !rounds(it, edge) }
            }
        }
    }
    return shut + cones
}

/** What the strips a move closed up leave: the edges [rejoined] there, those [anew] among them, and their corners. */
internal class StripsLeft(
    private val edgesAt: Map<Vertex, List<Edge>>,
    private val facesOf: Map<Edge, List<Face>>,
    private val rejoined: Set<Edge>,
    private val anew: Set<Edge>,
    private val tolerance: Tolerance,
) {
    // One new arc has two possible paths. Only one cancels the turn of the rest of the cylinder boundary.
    fun balanceArcs(placed: MutableMap<Edge, Edge>, stays: (Face) -> Boolean, movedLoop: (Loop) -> Loop) {
        val walls = anew.asSequence().filter { it.curve is Line && !it.isClosed && placed[it]?.curve?.period != null }
            .flatMap { facesOf.getValue(it) }.filter { it.surface is Cylinder && stays(it) }.distinct()
        walls.forEach { wall ->
            val edge = wall.edges.singleOrNull { it in anew && placed.getValue(it).curve.period != null } ?: return@forEach
            val arc = placed.getValue(edge)
            val curve = runBack(arc.curve) ?: return@forEach
            val loops = wall.loops.map(movedLoop)
            MoveWork.arcChecks += 1
            if (Face(wall.surface, wall.forward, loops, wall.name).boundedArea() == Double.NEGATIVE_INFINITY) {
                val start = arc.startVertex
                val end = arc.endVertex
                val (_, from, to) = spanOf(curve, start.position, end.position, false, tolerance)
                placed[edge] = Edge(curve, from, to, start, end)
            }
        }
    }

    // A plane cuts a cylinder along two parallel lines. The edge left at the corner selects one of them.
    fun alongCylinder(corner: Vertex, three: List<Face>): Vec3? {
        val cylinder = three.singleOrNull { it.surface is Cylinder } ?: return null
        val axis = (cylinder.surface as Cylinder).frame.z
        return edgesAt.getValue(corner).mapNotNull { edge ->
            if (edge !in rejoined) return@mapNotNull null
            val line = edge.curve as? Line ?: return@mapNotNull null
            if ((line.direction cross axis).length > tolerance.angular) return@mapNotNull null
            val pair = facesOf.getValue(edge)
            if (cylinder !in pair || pair.any { it !in three }) return@mapNotNull null
            val cap = three.singleOrNull { it !in pair }?.surface as? Plane ?: return@mapNotNull null
            val slope = line.direction dot cap.frame.z
            if (abs(slope) <= tolerance.angular) return@mapNotNull null
            line.point(-cap.signedDistance(line.origin) / slope)
        }.singleOrNull()
    }

    // The corner left by a collapsed strip can lie on the opposite side of the bore from the end of its seam.
    fun boreEnd(corner: Vertex, three: List<Face>): Vec3? {
        if (three.count { it.surface is Plane } != 2) return null
        val bore = three.singleOrNull { it.surface is Cylinder && !it.forward } ?: return null
        val edge = edgesAt.getValue(corner).singleOrNull { edge ->
            edge in rejoined && edge !in anew && facesOf.getValue(edge).let { pair -> bore in pair && pair.all { it in three } }
        } ?: return null
        return edge.curve.point(if (edge.startVertex == corner) edge.start else edge.end)
    }
}
