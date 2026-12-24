package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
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
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import kotlin.math.abs

internal class InsetOpening(private val wall: Double, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun consumesBlend(slot: Face): Boolean = slot.surface is Plane && slot.loops.size == 1 && slot.edges.any { rim ->
        val blend = across(slot, rim)?.takeIf { it.surface is BSplineSurface } ?: return@any false
        val ends = blend.edges.filter { it.curve is Circle }
        ends.size == 2 && ends.all { consumed(blend, it, slot) }
    }

    private fun across(face: Face, edge: Edge): Face? = incident(edge).singleOrNull { it !== face }

    private fun consumed(blend: Face, end: Edge, slot: Face): Boolean {
        val roll = across(blend, end)?.takeIf { it.forward } ?: return false
        val tube = roll.surface as? Cylinder ?: return false
        return tube.radius < wall && roll.edges.any { edge ->
            edge.curve is Line && across(roll, edge) === slot &&
                (roll.normalAtMiddleOf(edge) - slot.normalAtMiddleOf(edge)).length <= fit.angular
        }
    }

    // The vanished rounds leave the offset supports to run directly into the opening.
    fun extend(slot: Face, core: Body): Body? {
        val inner = inset(slot, core) ?: return null
        return Shells.moveFace(core, inner.name, wall, fit).orNull()?.let { extended ->
            slot.loops.single().coedges.fold(extended) { cavity, use -> trimmed(slot, use, cavity) ?: return null }
        }
    }

    private fun trimmed(slot: Face, use: Coedge, cavity: Body): Body? {
        val side = across(slot, use.edge) ?: return null
        return if (side.surface is Plane && use.edge.curve is Line) {
            stop(cavity, use, slot.normalAtMiddleOf(use.edge), side)
        } else {
            cavity
        }
    }

    private fun inset(slot: Face, core: Body): Face? {
        if (slot.loops.size != 1) return null
        val plane = slot.surface as? Plane ?: return null
        val normal = slot.normalAt(plane.frame.origin)
        val inner = core.facesMeeting(slot.bounds, wall + fit.linear).singleOrNull { patch ->
            val back = patch.surface as? Plane ?: return@singleOrNull false
            val span = (plane.frame.origin - back.frame.origin) dot normal
            abs(span - wall) <= fit.linear && (patch.normalAt(back.frame.origin) - normal).length <= fit.angular &&
                patch.interiorPoints().any { slot.locate(it + normal * wall, fit) == Containment.INSIDE }
        }
        return inner?.takeIf { it.loops.size == 1 && core.facesCalled(it.name).size == 1 }
    }

    fun opens(slot: Face, mouth: Body, cut: Body): Boolean = mouth.facesMeeting(slot.bounds, fit.linear).any { patch ->
        val plane = patch.surface as? Plane ?: return@any false
        val normal = slot.normalAt(plane.frame.origin)
        (patch.normalAt(plane.frame.origin) - normal).length <= fit.angular && patch.interiorPoints().any { p ->
            val back = p - normal * wall
            abs((slot.surface as Plane).signedDistance(p)) <= fit.linear && slot.locate(p, fit) == Containment.INSIDE &&
                cut.locate(p, fit) == Containment.OUTSIDE && mouth.locate(back, fit) == Containment.INSIDE &&
                cut.locate(back, fit) == Containment.OUTSIDE
        }
    }

    // A reentrant ledge keeps a strip one wall wide along the original edge.
    private fun stop(core: Body, use: Coedge, normal: Vec3, side: Face): Body? {
        val edge = use.edge
        val a = edge.startVertex.position
        val b = edge.endVertex.position
        val along = (if (use.forward) b - a else a - b).normalized()
        val inward = normal cross along
        val direction = side.normalAtMiddleOf(edge)
        val slope = direction dot inward
        if (slope <= fit.angular) return core
        // Stop at the offset side plane throughout the strip from the inner face to the opening.
        fun lower(x: Double) = Vec2(x, (-wall - x * (direction dot normal)) / slope)

        val section = Profile.polygon(listOf(lower(-wall), lower(0.0), Vec2(0.0, wall), Vec2(-wall, wall)))
        val frame = Frame(use.endVertex.position, normal, inward)
        val strip = Solids.extrude(section, frame, a.distanceTo(b), "shell.ledge", fit).orNull() ?: return null
        return cutCavity(core, strip, fit)
    }
}
