package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.offset
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesMeeting

internal class BoreBevel private constructor(private val tube: Cylinder, private val cap: Face) {
    companion object {
        fun of(pick: Face, incident: (Edge) -> List<Face>): BoreBevel? {
            if (pick.surface !is BSplineSurface || pick.loops.size != 1) return null
            val (ends, rails) = pick.edges.partition { it.curve is Line }
            if (ends.size != 2 || rails.size != 2 || rails.any { it.curve !is BSplineCurve }) return null
            val mates = rails.mapNotNull { edge -> incident(edge).singleOrNull { it !== pick } }
            val tube = mates.singleOrNull { it.surface is Cylinder && !it.forward }?.surface as? Cylinder
            val cap = mates.singleOrNull { it.surface is Cone || it.surface is Torus }
            return if (tube == null || cap == null) null else BoreBevel(tube, cap)
        }
    }

    fun trimmed(core: Body, thickness: Double, fit: Tolerance, sector: (Cylinder) -> Body?): Body? {
        val wall = sector(tube) ?: return null
        val cut = Booleans.subtract(core, wall, fit).orNull() ?: return null
        val bore = tube.offset(thickness)
        val local = cut.facesMeeting(wall.bounds, fit.linear)
        val cylinder = local.singleOrNull { it.on(bore, fit) && core.faceNamed(it.name) !== it } ?: return null
        val stop = cap.surface.offset(if (cap.forward) -thickness else thickness)
        // The bore must end on the offset cap without leaving any end of the cutting sector.
        val contacts = cut.facesBeside(cylinder).any { it.on(stop, fit) }
        val prior = core.facesMeeting(wall.bounds, fit.linear).mapTo(mutableSetOf()) { it.surface }
        return cut.takeIf { contacts && local.all { it === cylinder || it.surface in prior } }
    }

    private fun Face.on(target: Surface, fit: Tolerance): Boolean =
        edges.firstOrNull()?.let { surface.coincidesWith(target, fit, it.midpoint) } == true
}
