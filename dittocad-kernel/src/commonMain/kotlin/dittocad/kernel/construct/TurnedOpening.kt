package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.renamed
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal class TurnedOpening(
    private val body: Body,
    private val thickness: Double,
    private val fit: Tolerance,
    private val incident: (Edge) -> List<Face> = body::facesOn,
) {
    fun opened(face: FaceName, name: String, closed: () -> Body?): Body? {
        val slot = body.facesCalled(face).singleOrNull() ?: return null
        val cone = slot.surface as? Cone ?: return null
        val bevel = bevel(slot, cone) ?: return null
        val profile = bevel.section(slot, abs(cone.slope))
        return outcomeOf { closed()?.let { bevel.open(it, slot, name, profile) } }.orNull()
    }

    private fun bevel(slot: Face, cone: Cone): Bevel? {
        val simple = slot.loops.size == 1 && slot.edges.size == 4 && abs(cone.slope) > fit.angular
        if (!simple) return null
        val (rings, ends) = slot.edges.partition { it.curve is Circle }
        if (rings.size != 2 || !ends.all { tangent(it, slot) }) return null
        val walls = rings.mapNotNull { edge -> other(edge, slot)?.let { Ring(edge, it) } }
        return between(walls)?.takeIf { it.aligned(slot, cone) }
    }

    private fun between(walls: List<Ring>): Bevel? {
        val tube = walls.singleOrNull { it.wall.surface is Cylinder } ?: return null
        val cap = walls.singleOrNull { it.wall.surface is Plane } ?: return null
        val z = cap.wall.normalAtMiddleOf(cap.edge)
        return Bevel(tube, cap, z)
    }

    private fun other(edge: Edge, slot: Face) = incident(edge).singleOrNull { it !== slot }

    private fun tangent(edge: Edge, slot: Face): Boolean {
        val side = other(edge, slot) ?: return false
        return edge.curve is Line && side.surface is Plane &&
            side.normalAtMiddleOf(edge).distanceTo(slot.normalAtMiddleOf(edge)) <= fit.angular
    }

    private class Ring(val edge: Edge, val wall: Face) {
        val circle = edge.curve as Circle
        val center = circle.frame.origin
        val span = edge.end - edge.start

        fun start(z: Vec3): Vec3 {
            val use = Coedge(edge, (circle.frame.z dot z) > 0.0)
            return (use.startVertex.position - center).normalized()
        }
    }

    private inner class Bevel(val tube: Ring, val cap: Ring, val z: Vec3) {
        private val sign = if (tube.wall.forward) -1.0 else 1.0
        private val radius = tube.circle.radius
        private val height = (cap.center - tube.center) dot z
        private val x = tube.start(z)
        private val frame = Frame(tube.center, x, z)

        fun aligned(slot: Face, cone: Cone): Boolean {
            val shaft = tube.wall.surface as Cylinder
            val radiusChange = sign * (cap.circle.radius - radius)
            val length = maxOf(radius, cap.circle.radius)
            val square = listOf(shaft.frame, cone.frame, tube.circle.frame, cap.circle.frame).all {
                (it.z cross z).length <= fit.angular && ((it.origin - tube.center) cross z).length <= fit.linear
            }
            val sector = tube.span > fit.angular && tube.span < tube.circle.period &&
                abs(cap.span - tube.span) * length <= fit.linear && x.distanceTo(cap.start(z)) * length <= fit.linear
            val held = slot.forward == tube.wall.forward && abs(shaft.radius - radius) <= fit.linear
            return square && sector && held && height > fit.linear && radiusChange > fit.linear &&
                abs(radiusChange - height * abs(cone.slope)) <= fit.linear
        }

        fun section(slot: Face, slope: Double): List<Vec2> {
            val top = height - thickness
            val foot = thickness / slope
            val scale = hypot(1.0, slope)
            val bore = radius + sign * thickness
            val lip = radius + sign * slope * top
            val end = -thickness * slope / (scale + 1.0)
            val mouth = (top - foot) * scale
            if (mouth < -fit.linear && top - end > fit.linear) {
                return listOf(Vec2(bore, top), Vec2(lip + sign * thickness * scale, top), Vec2(bore, end))
            }
            if (mouth <= fit.linear) {
                fail(
                    FailureKind.INVALID_INPUT,
                    "the walls behind ${tube.wall.name} and ${cap.wall.name} meet across ${slot.name}",
                    faces = listOf(slot.name, tube.wall.name, cap.wall.name),
                    remedy = "use thinner walls",
                )
            }
            // At a fixed height the offset cone moves radially by thickness times the slant per unit height.
            return listOf(
                Vec2(bore, foot),
                Vec2(lip, top),
                Vec2(lip + sign * thickness * scale, top),
                Vec2(bore, end),
            )
        }

        private fun point(p: Vec2, angle: Double) = tube.center + (x * cos(angle) + (z cross x) * sin(angle)) * p.x + z * p.y

        private fun fits(floor: Face, section: List<Vec2>): Boolean {
            val corners = floor.loops.singleOrNull()?.coedges?.map { it.startVertex.position }.orEmpty()
            val ends = section.takeLast(2).flatMap { listOf(point(it, 0.0), point(it, tube.span)) }
            val rims = floor.edges.filter { it.curve is Circle }
            val middle = section.takeLast(2).map { point(it, tube.span / 2) }
            return floor.surface is Cone && corners.size == ends.size && rims.size == 2 &&
                rims.all { abs(it.end - it.start - tube.span) * (it.curve as Circle).radius <= fit.linear } &&
                middle.all { p -> rims.any { it.midpoint.distanceTo(p) <= fit.linear } } &&
                ends.all { p -> corners.any { it.distanceTo(p) <= fit.linear } }
        }

        fun open(closed: Body, slot: Face, name: String, section: List<Vec2>): Body? {
            val floor = closed.faceNamed(FaceName("$name.${slot.name.value}")) ?: return null
            if (section.any { it.x <= fit.linear } || !fits(floor, section)) return null
            val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
            val tool = Solids.revolve(Profile.polygon(section), frame, axis, tube.span, "$name.opening", fit).orNull() ?: return null
            val named = named(tool, name)
            val witnesses = if (section.size == 3) {
                listOf(point(section.reduce(Vec2::plus) * (1.0 / section.size), tube.span / 2))
            } else {
                section.chunked(2).map { (a, b) -> point((a + b) * 0.5, tube.span / 2) }
            }
            return Booleans.subtract(closed, named, fit).orNull()?.takeIf { made ->
                witnesses.all { made.locate(it, fit) == Containment.OUTSIDE } && BodyCheck.soundSince(made, listOf(body), fit)
            }
        }

        private fun named(tool: Body, name: String): Body {
            val sides = tool.faces.mapNotNull { face ->
                val wall = when (val surface = face.surface) {
                    is Cylinder -> tube.wall
                    is Plane -> cap.wall.takeIf { (surface.frame.z cross z).length <= fit.angular }
                    else -> null
                }
                wall?.let { face.name to FaceName("$name.${it.name.value}") }
            }.toMap()
            return tool.renamed { sides[it] ?: it }
        }
    }
}
