package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.meetingThrough
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class RimSections(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)

    fun moved(distance: Double): Body? {
        val surface = face.surface as? Cylinder ?: return null
        val radius = surface.radius + if (face.forward) distance else -distance
        if (abs(distance) <= tolerance.linear || radius <= tolerance.linear) return null
        val caps = Landing(surface.copy(radius = radius))
        return caps.strips()?.let { joined(caps.surface, it, distance > 0.0) }
    }

    private fun sides(surface: Cylinder): Map<Coedge, Side>? {
        val uses = face.loops.flatMap { it.coedges }
        if (uses.isEmpty() || uses.size != face.edges.size || uses.any { it.edge.isClosed }) return null
        val sides = uses.associateWith { side(it, surface) ?: return null }
        return sides.takeIf { sides.values.any { it.wall == null } && sides.values.any { it.wall != null || it.sheet is Ruled } }
    }

    private fun joined(surface: Cylinder, strips: List<Strip>, out: Boolean): Body? {
        val tops = strips.associate { it.base to it.top }
        val cap = Face(surface, face.forward, face.loops.map { Loop(it.coedges.map(tops::getValue)) }, face.name, face.origins)
        val panels = strips.mapIndexedNotNull { i, strip -> strip.panel(FaceName("${face.name.value}~step$i")) }
        val walls = strips.mapNotNull { strip -> strip.side.wall?.let { it to strip } }.groupBy({ it.first }, { it.second })
        val changed = walls.mapValues { (wall, parts) ->
            val replacements = parts.associate { it.base.edge to it.back }
            wall.withLoops(wall.loops.map { loop -> Loop(loop.coedges.flatMap { replacements[it.edge] ?: listOf(it) }) })
        }
        return CrossingWalls(body, face, tolerance).join(listOf(cap), panels, changed, out)
    }

    private fun side(use: Coedge, landing: Cylinder): Side? {
        val edge = use.edge
        val wall = neighbours(edge).singleOrNull { it !== face } ?: return null
        if (!smoothAlong(edge, face, wall, tolerance)) {
            return if (wall.surface is Plane || wall.surface is Cylinder || wall.surface is Cone) Side(use, wall.surface, wall) else null
        }
        val curve = edge.curve
        val sheet = when {
            curve is Line || (curve is Circle && across(curve, landing)) -> {
                val tangent = curve.derivative((edge.start + edge.end) / 2)
                Plane(Frame.fromZ(edge.midpoint, tangent cross face.normalAt(edge.midpoint)))
            }
            curve is Circle || curve is BSplineCurve || curve is Ellipse -> Ruled(curve, ContactCurve(curve, landing), edge.start..edge.end)
            else -> null
        }
        return sheet?.let { Side(use, it, null) }
    }

    /** Whether [circle] stands square to the axis of [cylinder] all the way round. */
    private fun across(circle: Circle, cylinder: Cylinder): Boolean =
        (circle.frame.z cross cylinder.frame.z).length * cylinder.radius <= tolerance.linear

    private inner class Landing(val surface: Cylinder) {
        private val axis = surface.frame.z

        fun strips(): List<Strip>? {
            val sides = sides(surface) ?: return null
            return face.loops.flatMap { loop -> strips(loop.coedges.map(sides::getValue)) ?: return null }
        }

        private fun strips(sides: List<Side>): List<Strip>? {
            val rails = sides.mapIndexed { i, side ->
                val before = sides[(i + sides.lastIndex) % sides.size]
                rail(before, side) ?: return null
            }
            return sides.mapIndexed { i, side ->
                val a = rails[i]
                val b = rails[(i + 1) % rails.size]
                val top = top(side, a.endVertex, b.endVertex) ?: return null
                Strip(side, top, listOf(b, top.reversed(), a.reversed()))
            }
        }

        private fun rail(before: Side, after: Side): Coedge? {
            val start = after.use.startVertex
            val point = start.position
            val radial = surface.point(surface.parameters(point))
            if (before.wall == null && after.wall == null) {
                val delta = radial - point
                return borders.between(Line(point, delta.normalized()), start, Vertex(radial))
            }
            val smooth = if (before.wall == null) before else after
            if (smooth.wall != null || smooth.use.edge.curve !is Line) return null
            return (before.wall ?: after.wall)?.let { wall ->
                onEnd(wall, point, radial)?.let { tip -> section(smooth.sheet, wall.surface, start, Vertex(tip)) }
            }
        }

        // The new generator cuts the end wall on the same side as the old one.
        private fun onEnd(wall: Face, point: Vec3, radial: Vec3): Vec3? {
            val facing = wall.normalAt(point) dot axis
            if (abs(facing) <= tolerance.angular) return null
            val plane = wall.surface as? Plane
            if (plane != null) return radial - axis * (plane.signedDistance(radial) / (plane.frame.z dot axis))
            val line = Line(radial, axis)
            val extent = wall.bounds.size.length
            return curveSurfaceContact(line, -extent, extent, wall.surface, tolerance).parameters.map(line::point)
                .singleOrNull { (wall.normalAt(it) dot axis) * facing > 0.0 }
        }

        private fun top(side: Side, a: Vertex, b: Vertex): Coedge? {
            val use = side.use
            if (side.wall != null) return section(surface, side.sheet, a, b)?.takeIf { turn(it) * turn(use) > 0.0 }
            val edge = use.edge
            val moved = when (val curve = edge.curve) {
                is Line -> return borders.between(Line(a.position, curve.direction), a, b)?.takeIf { it.forward == use.forward }
                else -> (side.sheet as? Ruled)?.second ?: (curve as? Circle)?.copy(radius = surface.radius)
            }
            val (start, end) = if (use.forward) a to b else b to a
            return moved?.let { Coedge(Edge(it, edge.start, edge.end, start, end), use.forward) }
        }

        private fun turn(use: Coedge): Double {
            val tangent = use.edge.curve.derivative(use.startParameter)
            val normal = surface.normal(surface.parameters(use.startVertex.position))
            return (normal cross tangent) dot (if (use.forward) axis else -axis)
        }
    }

    private fun section(first: Surface, second: Surface, a: Vertex, b: Vertex): Coedge? {
        val ends = listOf(a.position, b.position)
        val box = Aabb.of(ends).grown(a.position.distanceTo(b.position))
        val meeting = meetingThrough(first, second, tolerance, box, ends) as? SurfaceIntersection.Curves ?: return null
        val curve = meeting.curves.singleOrNull { curve -> ends.all { on(curve, it) } } ?: return null
        return borders.between(curve, a, b)
    }

    private fun on(curve: Curve, point: Vec3) = point.distanceTo(curve.point(curve.parameter(point))) <= tolerance.linear

    private class Side(val use: Coedge, val sheet: Surface, val wall: Face?)

    private class Strip(val side: Side, val top: Coedge, val back: List<Coedge>) {
        val base = side.use

        fun panel(name: FaceName): Face? {
            if (side.wall != null) return null
            val edge = base.edge
            val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
            val outward = tangent cross (top.edge.midpoint - edge.midpoint)
            val normal = side.sheet.normal(side.sheet.parameters(edge.midpoint))
            val forward = ((normal dot outward) > 0.0) == base.forward
            return Face(side.sheet, forward, listOf(Loop(listOf(base) + back)), name)
        }
    }
}
