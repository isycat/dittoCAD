package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.meeting
import kotlin.math.PI
import kotlin.math.abs

/**
 * A turned face offset by itself: a wall stands along each circle where it ran smoothly into the face beside it, and
 * the faces it met at an angle, across its ends, run on or are cut back to it.
 */
internal class TurnedOffset(private val body: Body, private val face: Face, asked: Tolerance) {
    private val tolerance = asked.meeting(body)
    private val borders = RoundBorders(tolerance)
    private val steps = NormalSteps(body, face, tolerance)

    fun moved(distance: Double): Body? {
        val advance = if (face.forward) distance else -distance
        val landing = steps.offset(advance)?.takeIf { abs(distance) > tolerance.linear } ?: unmet()
        val loops = face.loops.map { loop -> loop.coedges.map { sideOf(it, advance) ?: unmet() } }
        val sides = loops.flatten()
        if (sides.none { it.wall != null } || sides.none { it.wall == null }) return null
        val strips = loops.map { stripsOf(it, landing, distance) ?: unmet() }
        val tops = strips.map { loop -> Loop(loop.mapNotNull { it.top }) }
        val cap = Face(landing, face.forward, tops, face.name, face.origins)
        val made = strips.flatten()
        val panels = made.filter { it.side.wall == null }.mapIndexed { i, strip -> strip.panel(FaceName("${face.name.value}~step$i")) }
        val walls = made.mapNotNull { strip -> strip.side.wall?.let { it to strip } }.groupBy({ it.first }, { it.second })
            .mapValues { (wall, parts) -> wall.across(parts) }
        return CrossingWalls(body, face, tolerance).join(listOf(cap), panels, walls, (advance > 0.0) == face.forward)
    }

    /** This wall with the edges it met the face along replaced by its new border with the face offset and with the walls beside it. */
    private fun Face.across(parts: List<Strip>): Face {
        val replaced = parts.associate { it.side.use.edge to it.back }
        return Face(surface, forward, loops.map { loop -> Loop(loop.coedges.flatMap { replaced[it.edge] ?: listOf(it) }) }, name, origins)
    }

    private fun sideOf(use: Coedge, advance: Double): Side? {
        val beside = body.facesOn(use.edge).singleOrNull { it !== face } ?: return null
        if (!smoothAlong(use.edge, face, beside, tolerance)) {
            return Side(use, beside.surface, null, beside).takeUnless { use.edge.isClosed }
        }
        val (rim, sheet) = (use.edge.curve as? Circle)?.let { steps.circular(it, advance) } ?: return null
        return Side(use, sheet, rim, null)
    }

    private fun stripsOf(sides: List<Side>, landing: Surface, distance: Double): List<Strip>? {
        sides.singleOrNull()?.takeIf { it.use.edge.isClosed }?.let { return listOf(turned(it) ?: unmet()) }
        val before = { i: Int -> (i + sides.lastIndex) % sides.size }
        val after = { i: Int -> (i + 1) % sides.size }
        val rails = sides.mapIndexedTo(ArrayList()) { i, side -> listOf(railOf(sides[before(i)], side, distance) ?: unmet()) }
        val closed = sides.indices.filter { i ->
            sides[i].rim != null && rimOf(sides[i], rails[i].last().endVertex, rails[after(i)].last().endVertex) == null
        }
        closed.forEach { i ->
            val (from, to) = closedOver(sides[i], sides[before(i)].wall ?: unmet(), sides[after(i)].wall ?: unmet(), landing) ?: unmet()
            rails[i] = from
            rails[after(i)] = to
        }
        return sides.mapIndexed { i, side ->
            val (a, b) = rails[i] to rails[after(i)]
            if (i in closed) return@mapIndexed Strip(side, null, listOf(b.first(), a.first().reversed()))
            val top = topOf(side, landing, a.last().endVertex, b.last().endVertex) ?: unmet()
            Strip(side, top, b + top.reversed() + a.asReversed().map(Coedge::reversed))
        }
    }

    /**
     * The rails either side of [side], whose strip the two walls close over before the face offset: each runs up its wall
     * to where the walls meet, and both on along the edge they meet in to the face.
     */
    private fun closedOver(side: Side, before: Face, after: Face, landing: Surface): Pair<List<Coedge>, List<Coedge>>? {
        val at = side.use.edge.midpoint
        val box = Aabb.of(listOf(at)).grown(body.bounds.size.length)
        val seams = (intersect(before.surface, after.surface, tolerance, box) as? SurfaceIntersection.Curves)?.curves ?: unmet()
        val seam = seams.minByOrNull { it.point(it.parameter(at)).distanceTo(at) } ?: unmet()
        val peak = Vertex(nearest(seam, side.sheet, at) ?: unmet())
        val tip = Vertex(nearest(seam, landing, at) ?: unmet())
        val ridge = borders.between(seam, peak, tip) ?: unmet()
        val up = { wall: Face, corner: Vertex ->
            borders.crossing(side.sheet, wall.surface, corner, peak)?.let { borders.between(it, corner, peak) }?.let { listOf(it, ridge) }
        }
        return (up(before, side.use.startVertex) ?: unmet()) to (up(after, side.use.endVertex) ?: unmet())
    }

    /** A whole circle's strip, which no wall bounds. */
    private fun turned(side: Side): Strip? {
        val rim = side.rim ?: return null
        val edge = side.use.edge
        val at = Vertex(rim.point(edge.start))
        return Strip(side, Coedge(Edge(rim, edge.start, edge.end, at, at), side.use.forward), emptyList())
    }

    /** From the corner between [before] and [after] to where the face offset has it. */
    private fun railOf(before: Side, after: Side, distance: Double): Coedge? {
        val corner = after.use.startVertex
        val wall = before.wall ?: after.wall
        if (wall == null) {
            val up = face.normalAt(corner.position) * distance
            return NormalSteps.rail(corner, up)
        }
        val smooth = listOf(before, after).singleOrNull { it.wall == null } ?: unmet()
        val rim = smooth.rim ?: unmet()
        val tip = nearest(rim, wall.surface, corner.position)?.let(::Vertex) ?: unmet()
        return borders.crossing(smooth.sheet, wall.surface, corner, tip)?.let { borders.between(it, corner, tip) }
    }

    /** Where [rim] meets [surface] nearest [at], no further than a quarter of a turn off along a circle. */
    private fun nearest(rim: Curve, surface: Surface, at: Vec3): Vec3? {
        val near = rim.parameter(at)
        val reach = rim.period?.let { it / 2 / 2 } ?: body.bounds.size.length
        return curveSurfaceContact(rim, near - reach, near + reach, surface, tolerance).parameters.map(rim::point).minByOrNull {
            it.distanceTo(at)
        }
    }

    private fun topOf(side: Side, landing: Surface, a: Vertex, b: Vertex): Coedge? = when (side.rim) {
        null -> borders.crossing(landing, side.sheet, a, b)?.let { borders.between(it, a, b) }
        else -> rimOf(side, a, b)
    }

    /** The circle over [side] from [a] to [b]; null where the walls at its ends pass each other before it. */
    private fun rimOf(side: Side, a: Vertex, b: Vertex): Coedge? {
        val (use, rim) = side.use to (side.rim ?: return null)
        val (start, end) = if (use.forward) a to b else b to a
        val from = use.edge.start + wrapped(rim.parameter(start.position) - use.edge.start, -PI, 2 * PI)
        val to = use.edge.end + wrapped(rim.parameter(end.position) - use.edge.end, -PI, 2 * PI)
        return if (to > from) Coedge(Edge(rim, from, to, start, end), use.forward) else null
    }

    /** An edge of the face: the surface the strip over it lies on, with the circle that strip ends in, or the [wall] it met. */
    private class Side(val use: Coedge, val sheet: Surface, val rim: Circle?, val wall: Face?)

    private class Strip(val side: Side, val top: Coedge?, val back: List<Coedge>) {
        fun panel(name: FaceName): Face {
            val base = side.use
            val edge = base.edge
            val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
            val outward = tangent cross (checkNotNull(side.rim).point((edge.start + edge.end) / 2) - edge.midpoint)
            val normal = side.sheet.normal(side.sheet.parameters(edge.midpoint))
            val loops = if (back.isEmpty()) {
                listOf(Loop(listOf(base)), Loop(listOfNotNull(top?.reversed())))
            } else {
                listOf(Loop(listOf(base) + back))
            }
            return Face(side.sheet, ((normal dot outward) > 0.0) == base.forward, loops, name)
        }
    }
}
