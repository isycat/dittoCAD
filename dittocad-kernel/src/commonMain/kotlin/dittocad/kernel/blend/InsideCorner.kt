package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/**
 * Two straight convex edges blended together that meet at [vertex] on an inside corner, as the walls of an L do: each
 * edge's line runs on into the face both blends lie on. Cut each up to its own edge's end, the two blends leave a post
 * standing in the corner, which a ball rolled along either wall takes away. The body there is what lies within either
 * wall, and so is the blended body: each blend takes what lies in front of the other's wall, however that leans, and
 * behind it only what the other takes too, so the two blends' faces meet in a mitre.
 */
internal class InsideCorner(private val vertex: Vertex, private val one: Wedge, private val other: Wedge) {
    val wedges: List<Wedge> get() = listOf(one, other)

    /** The wall of each of [wedges], the face the other does not share. */
    val walls: List<Face> get() = listOfNotNull(wallAhead(other), wallAhead(one))

    /**
     * A blend's section carried past the corner, over [along] of its edge's line, and drawn [out] from the edge as far as
     * it is carried: the body stands beyond both its faces there, where the section's outer sides would otherwise part a
     * sliver from it. [wall] is the other blend's there, and it [leansAway] where what lies in front of it reaches past
     * the plane square to the edge at the corner.
     */
    private class RunOn(
        val wedge: Wedge,
        val along: ClosedFloatingPointRange<Double>,
        val out: Double,
        val wall: Face,
        val leansAway: Boolean,
    )

    /**
     * Each blend as far past the corner as the other blend is wide, measured along its own line, and as far back, but no
     * further than its own edge goes: where a wall leans, both take some of the body before either edge ends.
     */
    private fun runOn(tolerance: Tolerance): List<RunOn> = listOf(one, other).map { wedge ->
        val past = (widthOf(one) + widthOf(other)) / (directionOf(one) cross directionOf(other)).length
        val far = listOf(wedge.edge.startVertex, wedge.edge.endVertex).single { it !== vertex }
        val back = minOf(past, far.position.distanceTo(vertex.position))
        val at = (vertex.position - wedge.start) dot directionOf(wedge)
        val out = (vertex.position - far.position).normalized()
        val along = if (directionOf(wedge) dot out > 0.0) at - back..at + past else at - past..at + back
        val wall = checkNotNull(wallAhead(wedge))
        RunOn(wedge, along, past, wall, leansAway(wedge, out, wall.normalAt(vertex.position), tolerance))
    }

    /**
     * What the two blends take beyond the cuts of their own edges: what both sections hold, run on past the corner, and
     * what each holds past its edge's end up to the other's wall, where that leans away. [swept] is a blend's section
     * swept between two places along its edge's line, drawn so far out, and [held] what of it lies in front of a wall.
     */
    fun cutters(swept: (Wedge, Double, Double, Double) -> Body, held: (Body, Wedge, Face) -> Body, tolerance: Tolerance): List<Body> {
        val sections = runOn(tolerance).map { it to swept(it.wedge, it.along.start, it.along.endInclusive, it.out) }
        val both = Booleans.intersect(sections.first().second, sections.last().second, tolerance).orFail()
        val past = sections.filter { (on, _) -> on.leansAway }.map { (on, section) ->
            Booleans.intersect(section, held(section, on.wedge, on.wall), tolerance).orFail()
        }
        return listOf(both) + past
    }

    /** The walls its blends reach past its own: those [grownPast] and, each with its corner, those of [corners] along its edges. */
    fun furtherWalls(corners: List<InsideCorner>, grownPast: List<Face>): Map<Face, InsideCorner?> {
        val next = (corners - this).flatMap { other -> wedges.mapNotNull(other::wallAhead).map { it to other } }
        return (grownPast.associateWith { null } + next).filterKeys { it !in walls }
    }

    /** The section of the blend beside [wall], one of [walls], [swept] on past the corner. */
    fun sectionBeside(wall: Face, swept: (Wedge, Double, Double, Double) -> Body, tolerance: Tolerance): Body =
        runOn(tolerance).single { it.wall !== wall }.let { swept(it.wedge, it.along.start, it.along.endInclusive, it.out) }

    /** Whether the line of each blend's edge runs on past the corner behind the other's wall, into the face they share. */
    fun turnsIn(tolerance: Tolerance): Boolean = wedges.all { wedge ->
        val far = listOf(wedge.edge.startVertex, wedge.edge.endVertex).single { it !== vertex }
        val out = (vertex.position - far.position).normalized()
        wallAhead(wedge)?.let { it.normalAt(vertex.position) dot out < -tolerance.angular } == true
    }

    /** The wall of the other blend that [wedge]'s edge runs into here; null where [wedge] is no edge of this corner. */
    fun wallAhead(wedge: Wedge): Face? = when (wedge) {
        one -> other
        other -> one
        else -> null
    }?.let { across -> listOf(across.first, across.second).single { it !== wedge.first && it !== wedge.second } }

    /** Whether some of [wedge]'s section lies in front of the wall with [normal] on the plane square to [out] through the corner. */
    private fun leansAway(wedge: Wedge, out: Vec3, normal: Vec3, tolerance: Tolerance): Boolean =
        listOf(wedge.onFirst, wedge.onSecond, wedge.outside).any { on ->
            val across = (on - wedge.start).let { it - out * (it dot out) }
            (across dot normal) > tolerance.linear
        }

    private fun widthOf(wedge: Wedge): Double = listOf(wedge.onFirst, wedge.onSecond, wedge.outside).maxOf { it.distanceTo(wedge.start) }
}

/** The inside corners where just two of [wedges] meet, both straight, convex and between flat faces, one of them shared. */
internal fun insideCorners(wedges: List<Wedge>, tolerance: Tolerance): List<InsideCorner> = wedges
    .flatMap { wedge -> listOf(wedge.edge.startVertex, wedge.edge.endVertex).distinct().map { it to wedge } }
    .groupBy({ (vertex, _) -> vertex }, { (_, wedge) -> wedge })
    .mapNotNull { (vertex, met) ->
        val (one, other) = met.takeIf { it.size == 2 && it.all(::isStraightCut) } ?: return@mapNotNull null
        InsideCorner(vertex, one, other).takeIf {
            listOf(one.first, one.second).count { it === other.first || it === other.second } == 1 && it.turnsIn(tolerance)
        }
    }

private fun isStraightCut(wedge: Wedge): Boolean = !wedge.concave && wedge.varying == null && wedge.edge.curve is Line &&
    listOf(wedge.first, wedge.second).all { it.surface is Plane }

private fun directionOf(wedge: Wedge) = (wedge.edge.curve as Line).direction
