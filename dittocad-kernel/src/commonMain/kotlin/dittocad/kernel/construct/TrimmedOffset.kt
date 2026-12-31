package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Piece
import dittocad.kernel.geometry.Piecing
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.branchBetween
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.geometry.spanPatches
import dittocad.kernel.geometry.tracedThrough
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.box
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.heldOn
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal fun trimmedOffset(body: Body, face: Face, distance: Double, tolerance: Tolerance): Body? {
    val surface = face.surface
    if (distance >= 0.0 || face.loops.size != 1) return null
    val reach = face.edges.sumOf { it.startVertex.position.distanceTo(it.endVertex.position) }
    if (reach <= tolerance.linear || surface.periodU != null || surface.periodV != null) return null
    val along = if (face.forward) distance else -distance
    val offset = when (surface) {
        is BSplineSurface -> OffsetSurface(surface.runOnPastBorders(reach, tolerance), along).also { it.trimmed = true }
        is OffsetSurface -> OffsetSurface(surface.base, surface.distance + along).also { it.trimmed = true }
        else -> null
    }
    return offset?.let { OffsetRim(body, face, it, tolerance).moved() }
}

private class OffsetRim(
    private val body: Body,
    private val face: Face,
    private val offset: OffsetSurface,
    private val tolerance: Tolerance,
) {
    private val fit = tolerance.heldOn(body)
    private val removed = face.edges.toMutableSet()
    private val shortened = mutableMapOf<Edge, Edge>()
    private val further = mutableListOf<Vec3>()
    private val corners = mutableListOf<Vertex>()

    fun moved(): Body? {
        if (!face.loops.single().coedges.all { corner(it.startVertex) }) return null
        val region = corners.fold(face.box) { box, v -> box.including(v.position) }
        val sides = shortened.keys.flatMap(body::facesOn).distinct()
        val trims = sides.associateWith { side -> across(side, region) ?: return null }
        return closed(trims, region)
    }

    private fun closed(trims: Map<Face, Trim>, region: Aabb): Body? {
        val rim = ordered(trims.values.map { it.use.reversed() }) ?: return null
        val cover = Face(offset, face.forward, listOf(rim), face.name, face.origins)
        if (further.any { cover.rim.holds(offset.parameters(it)) } || !regular(cover, trims)) return null
        val changes = trims.mapValues { listOf(it.value.face) } + (face to listOf(cover))
        return carriedBody(body, changes, emptyList()).takeIf {
            BodyCheck.wholeSince(it, listOf(body), fit) && MassProperties.taken(it, body, region) < 0.0
        }
    }

    private fun corner(at: Vertex): Boolean {
        val rail = body.edgesEnding(at).singleOrNull { it !in removed } ?: return false
        val contact = curveSurfaceContact(rail.curve, rail.start, rail.end, offset, tolerance)
        if (rail in shortened || contact.liesOnSurface) return false
        if (contact.parameters.isNotEmpty()) return shorten(rail, at, contact.parameters)
        return pastEnd(rail, at)
    }

    private fun pastEnd(rail: Edge, at: Vertex): Boolean {
        val past = if (rail.startVertex === at) rail.endVertex else rail.startVertex
        val next = body.edgesEnding(past).filter { it !== rail }
        if (next.size != 2 || !removed.add(rail)) return false
        return next.all {
            it !in removed && it !in shortened &&
                shorten(it, past, curveSurfaceContact(it.curve, it.start, it.end, offset, tolerance).parameters)
        }
    }

    private fun shorten(rail: Edge, at: Vertex, parameters: List<Double>): Boolean {
        val low = rail.startVertex === at
        val t = (if (low) parameters.firstOrNull() else parameters.lastOrNull()) ?: return false
        parameters.filter { it != t }.mapTo(further, rail.curve::point)
        if (t <= rail.start || t >= rail.end) return false
        val hit = Vertex(rail.curve.point(t))
        corners += hit
        shortened[rail] = if (low) {
            Edge(rail.curve, t, rail.end, hit, rail.endVertex)
        } else {
            Edge(rail.curve, rail.start, t, rail.startVertex, hit)
        }
        return true
    }

    private class Trim(val face: Face, val use: Coedge)

    private fun across(side: Face, region: Aabb): Trim? {
        val wall = side.surface
        if (wall !is Plane && wall !is Cylinder && wall !is Cone) return null
        val loop = side.loops.singleOrNull { l -> l.coedges.any { it.edge in shortened } } ?: return null
        val left = loop.coedges.filter { it.edge !in removed }.map { Coedge(shortened[it.edge] ?: it.edge, it.forward) }
        val gap = left.indices.singleOrNull { left[it].endVertex !== left[(it + 1) % left.size].startVertex }
        return gap?.let { closeGap(side, loop, left, it, region) }
    }

    private fun closeGap(side: Face, loop: Loop, left: List<Coedge>, gap: Int, region: Aabb): Trim? {
        val a = left[gap].endVertex
        val b = left[(gap + 1) % left.size].startVertex
        if (a !in corners || b !in corners) return null
        val use = joined(side.surface, region, a, b) ?: return null
        val closed = Loop(left.take(gap + 1) + use + left.drop(gap + 1))
        return Trim(side.withLoops(side.loops.map { if (it === loop) closed else it }), use)
    }

    private fun joined(wall: Surface, region: Aabb, a: Vertex, b: Vertex): Coedge? {
        val p = a.position
        val q = b.position
        val space = region.grown(p.distanceTo(q))
        val paths = sequenceOf(
            { branchBetween(offset, wall, fit, p to q) },
            { tracedThrough(offset, wall, fit, space, p) },
        )
        return paths.firstNotNullOfOrNull { path ->
            val curve = outcomeOf { path() }.orNull() ?: return@firstNotNullOfOrNull null
            val start = curve.parameter(p)
            val end = curve.parameter(q)
            when {
                curve.point(start).distanceTo(p) > fit.linear || curve.point(end).distanceTo(q) > fit.linear -> null
                start < end -> Coedge(Edge(curve, start, end, a, b), true)
                start > end -> Coedge(Edge(curve, end, start, b, a), false)
                else -> null
            }
        }
    }

    private fun ordered(uses: List<Coedge>): Loop? {
        val next = uses.associateBy { it.startVertex }
        if (next.size != corners.size || uses.size != corners.size) return null
        val rim = generateSequence(uses.first()) { next[it.endVertex] }.take(uses.size).toList()
        return Loop(rim).takeIf { rim.distinct().size == uses.size && rim.last().endVertex === rim.first().startVertex }
    }

    private fun regular(cover: Face, trims: Map<Face, Trim>): Boolean {
        val base = offset.base
        val work = Piecing(fit.linear, 1.0 / base.hull.size.length)
        val distance = offset.distance
        fun safe(piece: Piece): Boolean {
            val range = piece.curvatures
            if (range != null && maxOf(distance * range.lowest, distance * range.highest) < 1.0) return true
            val inside = cover.rim.holds(Vec2(piece.span.middleU, piece.span.middleV))
            val seen = piece.seen
            return when {
                !inside && missesRim(piece, trims) -> true
                piece.fixed || piece.size <= fit.linear -> false
                inside && seen != null && maxOf(seen[0] * distance, seen[1] * distance) >= 1.0 -> false
                else -> piece.halves().all(::safe)
            }
        }
        return base.spanPatches().all { safe(work.root(it)) }
    }

    // A connected piece missing the rim is on the same side as its middle.
    private fun missesRim(piece: Piece, trims: Map<Face, Trim>): Boolean {
        val range = piece.curvatures
        val shift = range?.normal?.let { it * offset.distance }
        val radius = piece.size / 2 + abs(offset.distance) * (if (shift == null) 1.0 else range.turn) + fit.linear
        val middle = piece.box.center + (shift ?: Vec3.ZERO)
        return trims.none { (side, trim) ->
            trim.use.edge.box.contains(middle, radius) && abs(side.surface.signedDistance(middle)) <= radius
        }
    }
}
