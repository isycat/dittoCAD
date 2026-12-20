package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.BevelledValley.Border
import dittocad.kernel.construct.BevelledValley.Bounds
import dittocad.kernel.construct.BevelledValley.Corner
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.abs

// When a valley reaches the two crests exactly, each flank disappears and the bevels join over the old gap.
internal class CrestLand(private val body: Body, asked: Tolerance, private val adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit by lazy { asked.over(body) }

    fun moved(strip: Face, distance: Double): Body? {
        val shaft = strip.surface as? Cylinder ?: return null
        if (!strip.forward || distance <= fit.linear || !distance.isFinite()) return null
        val valley = BevelledValley(strip, shaft, fit, adjacent)
        val bounds = valley.bounds() ?: return null
        val target = shaft.copy(radius = shaft.radius + distance)
        return outcomeOf { Joined(valley, target).built(bounds) }.orNull()
    }

    private class End(val arc: Edge, val joined: Face, val old: List<Face>)

    private inner class Joined(val valley: BevelledValley, val target: Cylinder) {
        private val axis = target.frame.z

        fun built(bounds: Bounds): Body? {
            val ridges = bounds.sides.map { it.ridge ?: return null }
            if (!ridges.all(::reached)) return null
            val ends = bounds.ends.mapNotNull { end(it, bounds.sides) }
            return if (ends.size == bounds.ends.size) band(bounds, ridges, ends) else null
        }

        private fun reached(edge: Edge) = listOf(edge.startVertex, edge.endVertex).all {
            abs(target.signedDistance(it.position)) <= fit.linear
        }

        private fun band(bounds: Bounds, ridges: List<Edge>, ends: List<End>): Body? {
            val strip = valley.strip
            val edges = ridges + ends.map { it.arc }
            val band = Face(target, true, listOf(closedLoop(edges, target, true)), strip.name, strip.origins)
            val removed = bounds.sides.map { it.owner } + ends.flatMap { it.old.drop(1) }
            val changes = ends.associate { it.old.first() to listOf(it.joined) } + (strip to listOf(band))
            val made = carriedBody(body, changes + removed.associateWith { emptyList<Face>() }, emptyList())
            return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }

        private fun end(end: Border, sides: List<Border>): End? {
            val a = valley.corner(end, sides.first()) ?: return null
            val b = valley.corner(end, sides.last()) ?: return null
            if (!valley.ordered(end, a.start, b.start, a.tip, b.tip)) return null
            if (!a.bevel.surface.coincidesWith(b.bevel.surface, fit, end.edge.midpoint)) return null
            return joinedBevel(end.edge, a, b)
        }

        private fun joinedBevel(edge: Edge, a: Corner, b: Corner): End? {
            val cone = a.bevel.surface as Cone
            val origin = cone.frame.origin + axis * ((a.tip.position - cone.frame.origin) dot axis)
            val rim = Circle(cone.frame.copy(origin = origin), target.radius)
            val arc = RoundBorders(fit).between(rim, a.tip, b.tip)?.edge ?: return null
            val edges = (a.bevel.edges - a.edge) + (b.bevel.edges - b.edge) + edge + arc
            val shape = closedLoop(edges, cone, true)
            val joined = Face(cone, true, listOf(shape), a.bevel.name, a.bevel.origins + b.bevel.origins)
            return End(arc, joined, listOf(a.bevel, b.bevel))
        }
    }
}
