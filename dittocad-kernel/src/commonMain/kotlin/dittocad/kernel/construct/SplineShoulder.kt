package dittocad.kernel.construct

import dittocad.kernel.blend.meetingOf
import dittocad.kernel.blend.walk
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.liesOnSurface
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class SplineShoulder(
    private val core: Body,
    private val wall: Double,
    private val fit: Tolerance,
    private val shifted: (Face, Face) -> Boolean,
) {
    fun joined(taper: Face, mates: List<Face>): Body? {
        val blend = mates.singleOrNull { it.forward && it.surface is BSplineSurface } ?: return null
        val tube = mates.singleOrNull { it.forward && it.surface is Cylinder } ?: return null
        val planes = mates - blend - tube
        if (!planes.all { it.surface is Plane }) return null
        return joined(taper, blend, tube, planes)
    }

    private fun joined(taper: Face, blend: Face, tube: Face, planes: List<Face>): Body? {
        val cap = core.facesMeeting(taper.bounds, wall + fit.linear)
            .singleOrNull { it.surface is Cone && shifted(taper, it) } ?: return null
        val strips = walls(cap, taper) ?: return null
        val joint = junction(taper, blend, tube) ?: return null
        if (strips.none { face -> vertices(face).any { it.position.distanceTo(joint.position) <= fit.linear } }) return null
        val neighbours = strips.flatMapTo(linkedSetOf(), core::facesBeside) - strips
        val faces = supports(cap, neighbours, tube, blend, planes) ?: return null
        return ShoulderTrim(core, strips, faces, fit).joined()
    }

    private fun vertices(face: Face) = face.edges.flatMapTo(linkedSetOf()) { listOf(it.startVertex, it.endVertex) }

    private fun junction(taper: Face, blend: Face, tube: Face): Vertex? =
        (vertices(taper) intersect vertices(blend) intersect vertices(tube)).singleOrNull()

    private fun supports(cap: Face, supports: Set<Face>, tube: Face, blend: Face, planes: List<Face>): Shoulder? {
        val offset = supports.singleOrNull { follows(it, blend) } ?: return null
        val barrel = supports.singleOrNull { it.surface is Cylinder && shifted(tube, it) } ?: return null
        val sides = (supports - cap - offset - barrel).takeIf { it.size == 2 } ?: return null
        if (!sides.all { face -> planes.any { shifted(it, face) } }) return null
        val left = sides.singleOrNull { it in core.facesBeside(barrel) } ?: return null
        val right = sides.singleOrNull { it in core.facesBeside(offset) } ?: return null
        return Shoulder(cap, barrel, offset, left, right).takeIf { left !== right }
    }

    private fun follows(face: Face, blend: Face): Boolean {
        val offset = face.surface as? OffsetSurface ?: return false
        return offset.base == blend.surface && abs(offset.distance + wall) <= fit.linear
    }

    private fun walls(cap: Face, source: Face): Set<Face>? {
        val region = source.bounds.grown(wall + fit.linear)
        fun strip(face: Face): Boolean {
            val spline = face.surface as? BSplineSurface ?: return false
            val ruled = spline.degreeV == 1 && spline.net.first().size == 2
            return ruled && region.contains(face.bounds.min) && region.contains(face.bounds.max)
        }
        val seeds = core.facesBeside(cap).filter(::strip)
        if (seeds.size != 2) return null
        val walls = reachable(seeds.first()) { face -> core.facesBeside(face).filter(::strip) }
        return walls.toSet().takeIf { seeds.last() in it }
    }
}

private class Shoulder(val cone: Face, val barrel: Face, val blend: Face, val left: Face, val right: Face)

private class ShoulderTrim(
    private val core: Body,
    private val strips: Set<Face>,
    private val faces: Shoulder,
    private val fit: Tolerance,
) {
    private val rim = strips.flatMapTo(linkedSetOf()) { it.edges }
    private val points = rim.flatMapTo(linkedSetOf()) { listOf(it.startVertex, it.endVertex) }
    private val cuts = CrossingEdges(fit)
    private val rails = ShoulderRails(faces.blend.surface as OffsetSurface, faces.cone.surface as Cone, fit)

    private fun common(a: Face, b: Face) = a.edges.singleOrNull { b in core.facesOn(it) }

    fun joined(): Body? {
        val left = common(faces.cone, faces.left) ?: return null
        val right = common(faces.cone, faces.right) ?: return null
        val ellipse = common(faces.left, faces.barrel) ?: return null
        val onBarrel = common(faces.blend, faces.barrel) ?: return null
        val onPlane = common(faces.blend, faces.right) ?: return null
        val a = corner(left) ?: return null
        val first = kept(onBarrel) ?: return null
        val last = kept(onPlane) ?: return null
        val b = rails.crossing(first, faces.barrel) ?: return null
        val c = rails.crossing(last, faces.right) ?: return null
        val edges = mapOf(
            left to moved(left, a),
            right to moved(right, c.endVertex),
            ellipse to moved(ellipse, a),
            onBarrel to b,
            onPlane to c,
        )
        val barrel = cuts.section(faces.cone, faces.barrel, a, b.endVertex, fit)
        val blend = cuts.section(faces.cone, faces.blend, b.endVertex, c.endVertex, fit)
        return remade(edges.mapValues { it.value ?: return null }, barrel, blend)
    }

    private fun corner(edge: Edge): Vertex? {
        val start = listOf(edge.startVertex, edge.endVertex).singleOrNull { it in points } ?: return null
        val walls = listOf(faces.cone.surface, faces.left.surface, faces.barrel.surface)
        return meetingOf(walls, start.position, Tolerance.DEFAULT)?.let(::Vertex)
    }

    private fun kept(edge: Edge) = listOf(edge.startVertex, edge.endVertex).singleOrNull { it !in points }

    private fun moved(edge: Edge, at: Vertex): Edge? {
        val hold = kept(edge) ?: return null
        val curve = edge.curve
        val t = curve.parameter(at.position)
        val parameter = curve.period?.let { wrapped(t, (edge.start + edge.end - it) / 2, it) } ?: t
        val made = when {
            hold === edge.startVertex && parameter > edge.start -> Edge(curve, edge.start, parameter, hold, at)
            hold === edge.endVertex && parameter < edge.end -> Edge(curve, parameter, edge.end, at, hold)
            else -> null
        }
        return made?.takeIf { it.endGap <= fit.linear }
    }

    private fun remade(edges: Map<Edge, Edge>, barrel: Edge, blend: Edge): Body? {
        val sections = mapOf(
            faces.cone to listOf(barrel, blend),
            faces.barrel to listOf(barrel),
            faces.blend to listOf(blend),
            faces.left to emptyList(),
            faces.right to emptyList(),
        )
        val panels = sections.mapValues { (face, extra) ->
            listOf(trim(face, edges, extra) ?: return null)
        }
        val made = carriedBody(core, panels + strips.associateWith { emptyList() }, emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(core), fit) }
    }

    private fun trim(face: Face, edges: Map<Edge, Edge>, extra: List<Edge>): Face? {
        val loop = face.loops.singleOrNull { ring -> ring.coedges.any { it.edge in rim } } ?: return null
        val uses = loop.coedges
        fun changed(edge: Edge) = edge in rim || edge in edges
        val at = uses.indices.singleOrNull { index ->
            !changed(uses[index].edge) && changed(uses[(index + uses.lastIndex) % uses.size].edge)
        } ?: return null
        val keep = (uses.drop(at) + uses.take(at)).takeWhile { !changed(it.edge) }
        val path = uses.mapNotNull { edges[it.edge] } + extra
        val next = Loop(keep + walk(keep.last().endVertex, path))
        return face.withLoops(face.loops.map { if (it === loop) next else it })
    }
}

internal class ShoulderRails(private val offset: OffsetSurface, private val cone: Cone, private val fit: Tolerance) {
    fun crossing(anchor: Vertex, support: Face): Edge? {
        val curve = boundary(anchor, support) ?: return null
        val contact = curveSurfaceContact(curve, curve.from, curve.to, cone, Tolerance.DEFAULT)
        val t = contact.parameters.singleOrNull() ?: return null
        if (t <= curve.from || t >= curve.to) return null
        val follows = listOf(support.surface, offset).all { liesOnSurface(curve, curve.from, t, it, fit) }
        return if (follows) Edge(curve, curve.from, t, anchor, Vertex(curve.point(t))) else null
    }

    private fun boundary(anchor: Vertex, support: Face): BSplineCurve? {
        val base = offset.base
        if (!singleSpan(base)) return null
        val boundaries = listOf(0, base.net.first().lastIndex).map { index ->
            val points = base.net.map { row -> moved(row[index], support) ?: return null }
            BSplineCurve(base.degreeU, base.knotsU, points, base.weights?.map { it[index] })
        }
        return boundaries.singleOrNull { it.point(it.from).distanceTo(anchor.position) <= fit.linear }
    }

    private fun singleSpan(base: BSplineSurface): Boolean {
        if (base.degreeV != 2 || base.net.first().size != base.degreeV + 1) return false
        val knots = base.knotsV
        return knots[base.degreeV] == knots.first() && knots[base.degreeV + 1] == knots.last()
    }

    private fun moved(p: Vec3, support: Face): Vec3? {
        val distance = if (support.forward) offset.distance else -offset.distance
        return when (val side = support.surface) {
            is Plane -> p + side.frame.z * distance
            is Cylinder -> {
                val before = side.radius - distance
                if (before <= fit.linear) return null
                val z = side.frame.z
                val delta = p - side.frame.origin
                p + (delta - z * (delta dot z)) * (distance / before)
            }
            else -> null
        }
    }
}
