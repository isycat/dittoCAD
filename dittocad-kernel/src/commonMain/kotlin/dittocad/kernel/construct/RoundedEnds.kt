package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.sqrt

internal class RoundedEnds(private val thickness: Double, private val fit: Tolerance, private val body: Body) {
    fun joins(local: List<Face>, open: Set<FaceName>, exposed: (Vertex) -> Boolean): List<Body>? {
        val rounds = local.asSequence().filter { it.forward && it.surface is Cylinder && it.name !in open }
        val seams = rounds.flatMap { round ->
            round.loops.asSequence().flatMap { it.coedges }.mapNotNull { seam(round, it, open) }
        }
        return seams.filter { exposed(it.at) }.toList().map { it.fill() ?: return null }
    }

    private fun seam(round: Face, use: Coedge, open: Set<FaceName>): Seam? {
        val edge = use.edge
        if (edge.isClosed || edge.curve is Line) return null
        val face = body.facesOn(edge).singleOrNull { it !== round && it.forward && it.name !in open } ?: return null
        return (face.surface as? Cylinder)?.takeIf { concave(round, use, face) }?.let { wall ->
            crossing(round, edge, wall, open, "join.${face.name}.${round.name}")
        }
    }

    private fun concave(round: Face, use: Coedge, face: Face): Boolean {
        val edge = use.edge
        val along = edge.curve.derivative((edge.start + edge.end) / 2.0)
        val inward = if (use.forward) -along else along
        val cross = round.normalAt(edge.midpoint) cross face.normalAt(edge.midpoint)
        return (cross dot inward) > fit.angular * along.length
    }

    private fun crossing(round: Face, edge: Edge, wall: Cylinder, open: Set<FaceName>, name: String): Seam? {
        val roll = round.surface as Cylinder
        if (roll.radius <= thickness + fit.linear || abs(roll.frame.z dot wall.frame.z) > fit.angular) return null
        val ends = listOf(edge.startVertex, edge.endVertex)
        val at = ends.singleOrNull { (round.normalAt(it.position) cross wall.frame.z).length <= fit.angular } ?: return null
        val other = ends.single { it !== at }
        return corner(round, at, other, open)?.let { frame -> Seam(at, frame, wall, roll.radius, name).takeIf { it.reaches() } }
    }

    private fun corner(round: Face, at: Vertex, other: Vertex, open: Set<FaceName>): Frame? {
        val roll = round.surface as Cylinder
        val x = tangent(round, at, open) ?: return null
        val y = tangent(round, other, open) ?: return null
        val frame = Frame(at.position - x * roll.radius, x, y)
        val side = other.position - frame.origin - y * roll.radius
        return frame.takeIf { abs(x dot y) <= fit.angular && (side cross frame.z).length <= fit.linear }
    }

    private fun tangent(round: Face, v: Vertex, open: Set<FaceName>): Vec3? {
        val normal = round.normalAt(v.position)
        val flat = body.edgesEnding(v).filter { it.curve is Line && round in body.facesOn(it) }
            .flatMap { body.facesOn(it) }.singleOrNull { it.surface is Plane && it.name !in open } ?: return null
        return normal.takeIf { (it - flat.normalAt(v.position)).length <= fit.angular }
    }

    private inner class Seam(val at: Vertex, val basis: Frame, val wall: Cylinder, val radius: Double, val name: String) {
        private val offset = basis.origin - wall.frame.origin
        private val depth = offset dot basis.z
        private val height = offset dot basis.y
        private val inner = wall.radius - thickness

        fun reaches() = height >= 0.0 && height + radius < inner - fit.linear

        // Intersect the rounded strip with the annular wall on this side of its axis only.
        fun fill(): Body? = outcomeOf {
            val end = height + radius
            val min = sqrt((inner - end) * (inner + end)) / 2.0
            val max = wall.radius + thickness
            val start = if (depth < 0.0) -max else min
            val frame = basis.copy(origin = basis.origin + basis.z * (start - depth))
            val strip = Solids.extrude(roundedStrip(thickness, radius, 0.0), frame, max - min, name, fit).orFail()
            val base = wall.frame.origin + basis.x * ((offset dot basis.x) - thickness)
            val axis = Frame(base, basis.z, basis.x cross basis.z)
            val span = radius + 2.0 * thickness
            val outer = Solids.cylinder(wall.radius, span, "$name.outer", axis, fit).orFail()
            val core = Solids.cylinder(inner, span, "$name.core", axis, fit).orFail()
            val trimmed = Booleans.intersect(strip, outer, fit).orFail()
            Booleans.subtract(trimmed, core, fit).orFail()
        }.orNull()
    }
}
