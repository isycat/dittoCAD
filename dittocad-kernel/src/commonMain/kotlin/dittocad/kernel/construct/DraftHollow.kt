package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.wantedStill
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * The wall of a round hole drafted about a plane slanting across the hole. The wall it becomes stands on the ellipse that
 * plane cuts the hole in, and rises along the pull instead of along the hole: a channel, that leaves the hole on one side
 * and cuts into the body on the other. So the hole is filled in outside the channel, flush where the wall ended, and the
 * channel is cut through the body, held between the flat faces that rise from the wall.
 */
internal class DraftHollow(private val body: Body, private val face: Face, private val tolerance: Tolerance) {
    private val margin = face.bounds.size.length
    private val name = "${face.name.value}.draft"
    private val within = face.interiorPoints().firstOrNull()

    /** [body] with the hole's wall on [wall], its drafted surface; null where the wall bounds no hole, or no such body is made. */
    fun drafted(wall: BSplineSurface): Body? {
        if (face.forward || within == null) return null
        val channel = channelIn(wall) ?: return null
        val filled = filledRound(channel) ?: return null
        val cut = cutFor(channel) ?: return null
        val made = cut.fold(filled as Body?) { left, lump -> left?.let { Booleans.subtract(it, lump, tolerance).orNull() } } ?: return null
        val own = body.faces.toSet()
        val names = body.faces.mapTo(LinkedHashSet()) { it.name }
        return Body(Simplifier(tolerance, names, across = { a, b -> a !in own || b !in own }).run(made.faces))
            .takeIf { it.faces != body.faces && BodyCheck.wholeSince(it, listOf(body), tolerance) }
    }

    /** What [wall] holds, closed off level at both its ends and by the plane through its two straight sides. */
    private fun channelIn(wall: BSplineSurface): Body? {
        val span = wall.spanU
        fun rim(side: Int) = BSplineCurve(wall.degreeU, wall.knotsU, wall.net.map { it[side] })
        val rims = listOf(rim(0), rim(1))
        val corners = rims.map { rim -> Vertex(rim.point(span.start)) to Vertex(rim.point(span.endInclusive)) }
        val curved = rims.zip(corners) { rim, (from, to) -> Edge(rim, span.start, span.endInclusive, from, to) }
        val chords = corners.map { (from, to) -> straight(to, from) }
        val sides = listOf(straight(corners[0].first, corners[1].first), straight(corners[0].second, corners[1].second))
        val middle = curved.map(Edge::midpoint) + chords.map(Edge::midpoint)
        val centre = middle.reduce(Vec3::plus) / middle.size.toDouble()
        val round = listOf(Coedge(curved[0], true), Coedge(sides[1], true), Coedge(curved[1], false), Coedge(sides[0], false))
        val back = listOf(Coedge(chords[0], true), Coedge(sides[0], true), Coedge(chords[1], false), Coedge(sides[1], false))
        val ends = curved.zip(chords) { rim, chord -> listOf(Coedge(rim, true), Coedge(chord, true)) }
        val flats = (ends + listOf(back)).mapIndexed { index, uses -> flat(uses, centre, FaceName("$name.end$index")) ?: return null }
        val outward = (wall.normal(wall.parameters(curved[0].midpoint)) dot (curved[0].midpoint - chords[0].midpoint)) > 0.0
        val loop = Loop(round).let { if (outward) it else it.reversed() }
        val solid = Body(listOf(Face(wall, outward, listOf(loop), FaceName("$name.wall"))) + flats)
        return solid.takeIf { BodyCheck.findings(it, tolerance).isEmpty() }
    }

    private fun straight(from: Vertex, to: Vertex): Edge =
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }

    /** The flat face [uses] close round, facing away from [centre]; null where they lie in no one plane. */
    private fun flat(uses: List<Coedge>, centre: Vec3, called: FaceName): Face? {
        val round = uses.flatMap { listOf(it.startVertex.position, it.edge.midpoint) }
        val turned = round.indices.map { round[it] cross round[(it + 1) % round.size] }.reduce(Vec3::plus).normalized()
        val outward = ((round[0] - centre) dot turned) > 0.0
        val plane = Plane(Frame.fromZ(round[0], if (outward) turned else -turned))
        val loop = Loop(uses).let { if (outward) it else it.reversed() }
        return Face(plane, true, listOf(loop), called).takeIf { round.all { abs(plane.signedDistance(it)) <= tolerance.linear } }
    }

    /** [body] with the hole filled in outside [channel], as far along it as the wall went. */
    private fun filledRound(channel: Body): Body? {
        val bounds = grown(body.bounds, margin)
        val ends = ends() ?: return null
        val hole = roundSolid(face.surface)
        val room = ends.fold(hole) { left, (plane, positive) ->
            whileWanted(::wantedStill)
            val kept = halfSpaceBox(plane, positive, bounds to margin, name, tolerance)
            if (left == null || kept == null) null else Booleans.intersect(left, kept, tolerance).orNull()
        }
        val open = listOf(channel, body).fold(room) { left, taken -> left?.let { Booleans.subtract(it, taken, tolerance).orNull() } }
        val lumps = open?.let(::lumpsOnWall) ?: return null
        return lumps.fold(body as Body?) { left, lump -> left?.let { Booleans.union(it, lump, tolerance).orNull() } }
    }

    /** The flats the wall ends at where no face rises from it, each with whether the wall lies on the side its normal points to. */
    private fun ends(): List<Pair<Plane, Boolean>>? {
        val met = face.edges.map { it to (beside(it) ?: return null) }
        val falling = met.filter { (edge, other) -> smooth(edge, other) || !rises(edge, other) }
        val flats = falling.mapNotNull { (edge, other) ->
            if (smooth(edge, other)) levelAt(edge) else (other.surface as? Plane)?.let { it to !other.forward }
        }
        return flats.takeIf { it.size == falling.size }
    }

    /** The pieces of the body [channel] takes, none of them from behind the flat faces that rise from the wall. */
    private fun cutFor(channel: Body): List<Body>? {
        val rising = face.edges.mapNotNull { edge -> beside(edge)?.takeIf { !smooth(edge, it) && rises(edge, it) } }.distinct()
        if (rising.any { it.surface !is Plane }) return null
        // Two that meet at an outer corner of the body hold back only what lies behind them both.
        val groups = rising.fold(emptyList<List<Face>>()) { groups, wall ->
            val (met, apart) = groups.partition { group -> group.any { meetsOutside(it, wall) } }
            apart + listOf(met.flatten() + wall)
        }
        val held = groups.fold(channel as Body?) { left, group ->
            left?.let { behind(group) }?.let { Booleans.subtract(left, it, tolerance).orNull() }
        }
        return held?.let { Booleans.intersect(body, it, tolerance).orNull() }?.let(::lumpsOnWall)
    }

    private fun behind(walls: List<Face>): Body? {
        val bounds = grown(body.bounds, margin) to margin
        return walls.map { halfSpaceBox(it.surface as Plane, !it.forward, bounds, name, tolerance) }
            .reduce { a, b -> if (a == null || b == null) null else Booleans.intersect(a, b, tolerance).orNull() }
    }

    private fun meetsOutside(a: Face, b: Face): Boolean = a.edges.any { it in b.edges } && liesBehind(a, b) && liesBehind(b, a)

    private fun liesBehind(wall: Face, other: Face): Boolean =
        wall.interiorPoints().all { p -> other.surface.signedDistance(p) * (if (other.forward) 1.0 else -1.0) < -tolerance.linear }

    /** The lumps of [solid] that lie against the wall as it stands. */
    private fun lumpsOnWall(solid: Body): List<Body> = solid.shells.map(::Body).filter { lump ->
        lump.faces.any { side ->
            side.interiorPoints().firstOrNull()?.let { p ->
                abs(face.surface.signedDistance(p)) <= tolerance.linear && body.locate(p, tolerance) == Containment.BOUNDARY
            } ?: false
        }
    }

    private fun beside(edge: Edge): Face? = body.facesOn(edge).firstOrNull { it !== face }

    private fun smooth(edge: Edge, beside: Face): Boolean =
        (face.normalAt(edge.midpoint) cross beside.normalAt(edge.midpoint)).length <= tolerance.angular ||
            smoothAlong(edge, face, beside, tolerance)

    private fun rises(edge: Edge, beside: Face): Boolean =
        within != null && ((within - edge.midpoint) dot beside.normalAt(edge.midpoint)) > tolerance.linear

    /** The plane of the round [edge] and whether the wall lies on the side its normal points to. */
    private fun levelAt(edge: Edge): Pair<Plane, Boolean>? =
        (edge.curve as? Circle)?.let { Plane(it.frame) }?.let { level -> within?.let { level to (level.signedDistance(it) > 0.0) } }

    private fun roundSolid(surface: Surface): Body? = when (surface) {
        is Cylinder -> coneSolid(Cone(surface.frame, surface.radius, 0.0), grown(body.bounds, margin), margin, name, tolerance)
        is Cone -> coneSolid(surface, grown(body.bounds, margin), margin, name, tolerance)
        else -> null
    }
}
