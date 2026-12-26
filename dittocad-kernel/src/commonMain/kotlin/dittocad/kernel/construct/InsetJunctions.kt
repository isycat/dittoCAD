package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesMeeting
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

internal class InsetJunctions(
    private val source: Body,
    private val wall: Double,
    private val fit: Tolerance,
    private val open: Set<FaceName>,
) {
    fun trim(start: Body, local: List<Face>): Body {
        val trimmed = trimBeside(start, local.asSequence().filter { it.surface is Plane })
        return trimBeside(trimmed, local.asSequence().filter { it.surface is Torus && it.forward })
    }

    private fun trimBeside(start: Body, supports: Sequence<Face>): Body {
        val seams = supports.filter { it.name !in open }.flatMap { face ->
            face.loops.asSequence().flatMap { it.coedges.asSequence() }.mapNotNull { seam(face, it) }
        }
        return seams.fold(start) { core, seam -> seam.trim(core) }
    }

    private fun exposed(core: Body, edge: Edge): Boolean = core.edgesMeeting(edge.bounds, wall).any { rim ->
        listOf(rim.startVertex.position, rim.endVertex.position, rim.midpoint).any { edge.distanceTo(it) < wall - fit.linear }
    }

    private fun between(block: Body, box: Aabb, first: Cone, second: Cone): Body? {
        val one = inside(first, box)?.let { subtract(block, it) } ?: return null
        return inside(second, box)?.let { subtract(one, it) }
    }

    private fun seam(base: Face, use: Coedge): Seam? {
        val edge = use.edge
        if (edge.isClosed || edge.curve !is BSplineCurve) return null
        val round = source.facesOn(edge).singleOrNull { it !== base && it.forward && it.name !in open } ?: return null
        return when (round.surface) {
            is Cylinder, is Cone -> insideReach(base, round, use, wall, fit)?.let { Seam(base, edge, round, it) }
            else -> null
        }
    }

    private fun third(vertex: Vertex, first: Face, second: Face): Face? {
        val faces = source.edgesEnding(vertex).flatMap(source::facesOn).distinct()
        return faces.singleOrNull { it !== first && it !== second }?.takeUnless { it.name in open }
    }

    private inner class Seam(val base: Face, val edge: Edge, val round: Face, val reach: Double) {
        private val ends = listOf(edge.startVertex, edge.endVertex)
        private val normal = base.normalAt(edge.midpoint)
        private val floor = ((base.surface as? Plane)?.frame?.origin ?: edge.midpoint) - normal * wall

        fun trim(core: Body): Body {
            if (!exposed(core, edge)) return core
            val side = round.surface
            val cut = when {
                side is Cone && base.surface is Torus -> endOfRoll(side)
                side is Cone -> tapers(side)
                side is Cylinder && base.surface is Plane -> rolled(side)
                else -> null
            }
            return cut?.trim(core) ?: core
        }

        private fun endOfRoll(first: Cone): Cut? {
            val second = ends.mapNotNull(::tangentCone).singleOrNull() ?: return null
            val box = edge.bounds.grown(reach)
            val block = Solids.box(box.size, "shell.end", Frame(box.min, Vec3.X, Vec3.Y), fit).orNull() ?: return null
            return between(block, box, first, second)?.let { Cut(it, emptyList()) }
        }

        private fun tangentCone(end: Vertex): Cone? {
            val side = third(end, base, round)?.takeIf { it.forward } ?: return null
            return (side.surface as? Cone)?.takeIf { (base.normalAt(end.position) - side.normalAt(end.position)).length <= fit.angular }
        }

        private fun slab(box: Aabb) = DeMorganShell.junctionBox(box, listOf(floor to -normal), fit)

        private fun tangent(end: Vertex): Vec3? {
            val plane = third(end, base, round)?.takeIf { it.surface is Plane } ?: return null
            return plane.normalAt(end.position).takeIf { (round.normalAt(end.position) - it).length <= fit.angular }
        }

        private fun rolled(roll: Cylinder): Cut? {
            val radius = roll.radius - wall
            if (radius <= fit.linear) return null
            val flanks = ends.mapNotNull(::tangent)
            if (flanks.size != ends.size) return null
            val box = edge.bounds.grown(reach)
            val planes = ends.zip(flanks) { end, n -> (end.position - n * wall) to n }
            return roundedWall(roll, radius, box)?.let { kept ->
                slab(box)?.let { subtract(it, kept) }?.let { Cut(it, listOf(floor to normal) + planes) }
            }
        }

        private fun roundedWall(roll: Cylinder, radius: Double, box: Aabb): Body? {
            val (x, last) = ends.map { round.normalAt(it.position) }
            val axis = (x cross last).takeIf { it.length > fit.angular }?.normalized() ?: return null
            val y = axis cross x
            val finish = Vec2(last dot x, last dot y)
            val span = box.size.length
            val centre = roll.frame.origin + axis * ((edge.midpoint - roll.frame.origin) dot axis)
            val frame = Frame(centre - axis * span, x, y)
            val profile = turnedEnd(finish, radius, span)
            return Solids.extrude(profile, frame, span * 2, "shell.round", fit).orNull()
        }

        // At the three-way corner keep the inside of either inset cone and the inside of the inset plane.
        private fun tapers(first: Cone): Cut? {
            val other = ends.mapNotNull { third(it, base, round) }.singleOrNull { it.forward && it.surface is Cone } ?: return null
            val second = other.surface as Cone
            if (abs(first.frame.z dot normal) >= abs(second.frame.z dot normal)) return null
            val ring = base.edges.singleOrNull { it.curve is Circle && other in source.facesOn(it) }
            val adjacent = if (ring == null) sharedEdges(other) else listOf(ring)
            val box = adjacent.fold(edge.bounds) { b, e -> b.union(e.bounds) }.grown(reach)
            return when {
                ring != null -> returnWall(ring, other, first.frame.z)?.let { taperCut(first, second, box, it) }
                adjacent.isEmpty() -> null
                else -> taperCut(first, second, box, null)
            }
        }

        private fun taperCut(first: Cone, second: Cone, box: Aabb, flank: Flank?): Cut? {
            val block = slab(box) ?: return null
            val raw = if (flank == null) block else flank.remove(block, box) ?: return null
            return between(raw, box, first, second)?.let { Cut(it, listOfNotNull(floor to normal, flank?.plane)) }
        }

        private fun sharedEdges(other: Face): List<Edge> = round.edges.filter { rim ->
            source.facesOn(rim).any { f ->
                f === other || (f.forward && f.surface is Torus && f.name !in open && other in source.facesBeside(f))
            }
        }

        private fun returnWall(ring: Edge, other: Face, axis: Vec3): Flank? {
            val end = listOf(ring.startVertex, ring.endVertex).singleOrNull { it !in ends } ?: return null
            val side = third(end, base, other)?.takeIf { it.surface is Plane } ?: return null
            val n = side.normalAt(end.position)
            val at = (side.surface as Plane).frame.origin - n * wall
            val centre = (ring.curve as Circle).frame.origin
            val direction = if (((end.position - centre) dot axis) > 0.0) -axis else axis
            return Flank(at to n, centre to direction)
        }
    }

    private inner class Flank(val plane: Pair<Vec3, Vec3>, val across: Pair<Vec3, Vec3>) {
        fun remove(block: Body, box: Aabb): Body? =
            DeMorganShell.junctionBox(box.grown(wall), listOf(plane, across), fit)?.let { subtract(block, it) }
    }

    private fun inside(cone: Cone, box: Aabb): Body? {
        val heights = box.corners.map { (it - cone.frame.origin) dot cone.frame.z }
        val radius = cone.radius - wall * hypot(1.0, cone.slope)
        fun at(height: Double) = Vec2(radius + cone.slope * height, height)
        val low = at(heights.min() - wall)
        val high = at(heights.max() + wall)
        return if (minOf(low.x, high.x) > fit.linear) frustum(cone, low, high, fit) else null
    }

    private fun subtract(target: Body, tool: Body): Body? = Booleans.subtract(target, tool, fit).orNull()?.takeUnless { it.isEmpty }

    private inner class Cut(val tool: Body, val supports: List<Pair<Vec3, Vec3>>) {
        fun trim(core: Body): Body {
            val made = subtract(core, tool) ?: return core
            val caps = tool.faces.mapNotNull { it.surface as? Plane }.filterNot { plane ->
                supports.any { (point, axis) ->
                    (axis cross plane.frame.z).length <= fit.angular && abs(plane.signedDistance(point)) <= fit.linear
                }
            }.toSet()
            // The limits of the local construction must leave no face in the cavity.
            if (made.facesMeeting(tool.bounds, fit.linear).any { it.surface in caps }) return core
            return made.takeIf { BodyCheck.wholeSince(it, listOf(core), fit) } ?: core
        }
    }
}

/** How far from the seam [use] of [face] and [other] their walls, [wall] thick, meet; null where it is no inside seam. */
internal fun insideReach(face: Face, other: Face, use: Coedge, wall: Double, fit: Tolerance): Double? {
    val edge = use.edge
    val tangent = edge.curve.derivative((edge.start + edge.end) / 2.0)
    val along = if (use.forward) -tangent else tangent
    val normal = face.normalAt(edge.midpoint)
    val side = other.normalAt(edge.midpoint)
    if (((normal cross side) dot along) <= fit.angular * along.length) return null
    val reach = wall * sqrt(2.0 / (1.0 + (normal dot side)))
    return reach.takeIf { reach.isFinite() && reach - wall > fit.linear }
}

private fun turnedEnd(end: Vec2, radius: Double, span: Double): Profile {
    val start = Vec2(radius, -span)
    val path = listOf(
        Segment.LineTo(Vec2(radius, 0.0)),
        Segment.ArcTo(end * radius, Vec2(0.0, 0.0), true),
        Segment.LineTo(end * radius + Vec2(-end.y, end.x) * span),
        Segment.LineTo((end + Vec2(1.0, 0.0)) * -span),
        Segment.LineTo(start),
    )
    return Profile(ProfileLoop.Path(start, path))
}
