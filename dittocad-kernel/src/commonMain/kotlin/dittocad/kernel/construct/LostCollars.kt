package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal fun ShellChecks.withCollars(
    body: Body,
    staying: List<Face>,
    move: OffsetMove,
    name: String,
    thickness: Double,
    tolerance: Tolerance = Tolerance.DEFAULT,
): Body = try {
    cutPorts(body, staying, move, name, tolerance)
} catch (failed: FailureException) {
    val fit = tolerance.over(body)
    val affected = failed.failure.faces.mapNotNull(body::faceNamed)
    val lost = affected.firstOrNull(move::closesUp) ?: affected.firstOrNull { it.surface is BSplineSurface }
    if (failed.failure.kind != FailureKind.UNSUPPORTED_GEOMETRY || lost == null) throw failed
    val reduced = ClosingCollars(body, move, thickness, fit).withoutRounds(lost) ?: throw failed
    fun made(part: Body) = hollow(part, staying.mapNotNull { part.faceCalled(it.name) }, move, name)
    try {
        made(reduced)
    } catch (missed: FailureException) {
        val faces = missed.failure.faces.mapNotNull(reduced::faceNamed)
        val seed = faces.firstOrNull { it.surface is BSplineSurface }
        if (missed.failure.kind != FailureKind.UNSUPPORTED_GEOMETRY || seed == null) throw missed
        val through = CoveredDrill(reduced, thickness, fit).found(seed, name) ?: throw missed
        if (!through.movesWith(move, thickness)) throw missed
        val stock = through.withoutEndRounds(move) ?: throw missed
        through.drilled(made(stock)) ?: throw missed
    }
}

private class ClosingCollars(private val body: Body, private val move: OffsetMove, private val wall: Double, private val fit: Tolerance) {
    fun withoutRounds(seed: Face): Body? {
        val rails = mutableMapOf<FaceName, Set<Edge>>()
        fun closing(face: Face): Boolean {
            if (move.closesUp(face)) return true
            val rim = ends(face) ?: return false
            rails[face.name] = rim
            return true
        }
        if (!closing(seed)) return null
        val shut = reachable(seed) { body.facesBeside(it).filter(::closing) }.toSet()
        if (rails.isEmpty()) return null
        return Collapse(body, shut, fit.linear) { face, edge -> rails[face.name]?.let { edge in it } }.result()
    }

    private fun neighbour(face: Face, edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    private fun ends(face: Face): Set<Edge>? {
        val skin = face.surface as? BSplineSurface ?: return null
        val loop = face.loops.singleOrNull() ?: return null
        val edges = loop.coedges.map { it.edge }
        val links = edges.filter { edge ->
            val other = neighbour(face, edge)
            other != null && edge.curve is Circle && move.closesUp(other) && other.forward
        }
        val rails = edges.toSet() - links.toSet()
        val enough = links.size == 2 && rails.size == 2 && edges.size == face.edges.size
        val moved = enough && move.distanceOf(face) == -wall
        val shut = moved && skin.foldsOffset(if (face.forward) -wall else wall)
        return rails.takeIf { shut && across(face, edges, links, rails) }
    }

    private fun across(face: Face, edges: List<Edge>, links: List<Edge>, rails: Set<Edge>): Boolean {
        if (abs(edges.indexOf(links.first()) - edges.indexOf(links.last())) != 2) return false
        val ends = links.map { it.curve as Circle }
        val r = ends.first().radius
        if (r >= wall || abs(r - ends.last().radius) > fit.linear) return false
        val convex = links.zip(ends).all { (edge, circle) ->
            (face.normalAt(edge.midpoint) dot (edge.midpoint - circle.frame.origin)) > 0.0
        }
        val sides = rails.mapNotNull { neighbour(face, it) }
        return convex && sides.size == 2 && sides.all { side ->
            val sign = if (side.forward) 1.0 else -1.0
            ends.all { abs(side.surface.signedDistance(it.frame.origin) * sign + r) <= fit.linear }
        }
    }
}

internal class CoveredDrill(
    private val part: Body,
    private val wall: Double,
    private val fit: Tolerance,
    private val neighbours: (Face) -> Set<Face> = part::facesBeside,
) {
    fun found(seed: Face, name: String): ClosedDrill? {
        val rim = reachable(seed) { f -> neighbours(f).filter { it.surface is BSplineSurface } }.toSet()
        val bore = (rim.flatMap(neighbours).toSet() - rim).singleOrNull { it.surface is Cylinder && !it.forward } ?: return null
        val patch = reachable(bore) { f -> neighbours(f).filter { it.surface is BSplineSurface } }.toSet()
        val on = (patch.flatMap(neighbours).toSet() - patch).singleOrNull() ?: return null
        return if (covered(bore, on, patch)) cap(bore, on, patch, name) else null
    }

    private fun covered(bore: Face, on: Face, patch: Set<Face>): Boolean {
        val hole = bore.surface as Cylinder
        val shaft = on.surface as? Cylinder ?: return false
        val lips = neighbours(bore)
        val pierced = bore.edges.size == 2 && bore.edges.all { it.isClosed } && lips.size == 2
        val across = abs(shaft.frame.z dot hole.frame.z) <= fit.angular
        val centered = abs((shaft.frame.z cross hole.frame.z) dot (hole.frame.origin - shaft.frame.origin)) <= fit.linear
        val room = on.forward && shaft.radius - wall > hole.radius + wall
        val through = pierced && across && centered
        if (!room || !through) return false
        // Every point of a positive-weight spline lies in its control hull, and the enlarged drill is convex.
        return (patch - bore).all { f ->
            val skin = f.surface as BSplineSurface
            skin.net.all { row -> row.all { p -> hole.signedDistance(p) < wall - fit.linear } }
        }
    }

    private fun cap(bore: Face, on: Face, patch: Set<Face>, name: String): ClosedDrill? {
        val hole = bore.surface as Cylinder
        val shaft = on.surface as Cylinder
        val axis = hole.frame.z
        val origin = shaft.frame.origin
        val cuts = on.loops.filter { loop ->
            loop.coedges.singleOrNull()?.let { part.facesOn(it.edge).any { f -> f in patch } } == true
        }
        val levels = cuts.map { (it.coedges.first().edge.midpoint - origin) dot axis }
        if (cuts.size != 2 || on.loops.size <= cuts.size || levels.first() * levels.last() >= 0.0) return null
        val middle = hole.frame.origin + axis * ((origin - hole.frame.origin) dot axis)
        val start = hole.frame.copy(origin = middle - axis * shaft.radius)
        val tool = Solids.cylinder(hole.radius + wall, shaft.radius * 2, "$name.drill", start).orFail()
        if (part.facesMeeting(tool.bounds, wall).any { it !== on && it !in patch }) return null
        val barrel = on.withLoops(on.loops - cuts.toSet())
        val changes = patch.associateWith { emptyList<Face>() } + (on to listOf(barrel))
        return ClosedDrill(carriedBody(part, changes, emptyList()), tool, barrel, patch, name, fit)
    }
}

internal class ClosedDrill(
    val capped: Body,
    private val tool: Body,
    private val barrel: Face,
    private val patch: Set<Face>,
    private val name: String,
    private val fit: Tolerance,
) {
    private val axis = (barrel.surface as Cylinder).frame

    fun movesWith(move: OffsetMove, wall: Double): Boolean = move.distanceOf(barrel) == -wall && patch.all { move.distanceOf(it) == -wall }

    private fun coaxial(face: Face): Boolean {
        val frame = when (val surface = face.surface) {
            is Cylinder -> surface.frame
            is Cone -> surface.frame
            is Torus -> surface.frame
            is Plane -> return (surface.frame.z cross axis.z).length <= fit.angular
            else -> return false
        }
        return (frame.z cross axis.z).length <= fit.angular && ((frame.origin - axis.origin) cross axis.z).length <= fit.linear
    }

    private fun bevelRemains(bevel: Face, corners: Set<Face>, move: OffsetMove): Boolean {
        val rounds = capped.facesBeside(bevel)
        val closed = rounds.all { it in corners && it.forward && it.surface is Torus && it.edges.all(Edge::isClosed) }
        if (!bevel.forward || rounds.size != 2 || !closed) return false
        val sides = rounds.flatMap(capped::facesBeside).toSet() - bevel
        val end = sides.singleOrNull { it.surface is Plane }
        val stock = sides.singleOrNull { it.forward && it.surface is Cylinder }
        if (sides.size != 2 || end == null || stock == null) return false
        val cone = move.surfaceOf(bevel) as Cone
        val limit = (move.surfaceOf(end) as Plane).frame.origin
        val radius = (move.surfaceOf(stock) as Cylinder).radius
        val rim = cone.radius + cone.slope * ((limit - cone.frame.origin) dot cone.frame.z)
        return rim > fit.linear && rim < radius - fit.linear
    }

    // Only the rounds vanish where their bevel still reaches both supports.
    fun withoutEndRounds(move: OffsetMove): Body? {
        val run = reachable(barrel) { capped.facesBeside(it).filter(::coaxial) }
        val corners = run.filter(move::closesUp).toSet()
        if (corners.isEmpty()) return capped
        val bevels = corners.flatMap(capped::facesBeside).filter { it.surface is Cone }.toSet()
        val paired = bevels.flatMap(capped::facesBeside).toSet() == corners
        if (!paired || bevels.any { !bevelRemains(it, corners, move) }) return null
        return Collapse(capped, corners, fit.linear).result()
    }

    fun drilled(solid: Body): Body? {
        val at = solid.faceNamed(FaceName("$name.${barrel.name.value}")) ?: return null
        if (solid.facesMeeting(tool.bounds, fit.linear).any { it !== at }) return null
        return Booleans.subtract(solid, tool, fit).orFail().takeIf { BodyCheck.soundSince(it, listOf(solid), fit) }
    }
}
