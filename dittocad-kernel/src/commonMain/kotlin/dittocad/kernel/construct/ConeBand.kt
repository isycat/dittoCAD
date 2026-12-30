package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

// A slab with its entire top intact keeps each cut on the stock and extends the ruling up to the new top.
internal class ConeBand private constructor(private val cap: Face, private val panels: Set<Face>, private val tolerance: Tolerance) {
    private val rim = cap.edges.toSet()

    fun extended(source: Body, pick: Face, distance: Double): Map<Face, List<Face>>? {
        val back = CurvedOffsetSlab.backShiftOf(pick, distance, tolerance) ?: return null
        val slab = CurvedOffsetSlab.slabBetween(source, pick, back, distance, tolerance) ?: return null
        val landing = slab.facesCalled(cap.name).singleOrNull() ?: return null
        if (landing.edges.size != rim.size || landing.forward != cap.forward) return null
        val sides = panels.associateWith { was ->
            val side = slab.facesCalled(was.name).singleOrNull() ?: return null
            side.takeIf { it.forward == was.forward && it.surface::class == was.surface::class } ?: return null
        }
        val fit = Joining(landing.edges.toSet())
        if (!sides.all { (was, now) -> fit.placed(was, now) }) return null
        return (sides + (cap to landing)).mapValues { (was, now) -> listOf(fit.changed(was, now) ?: return null) }
    }

    private inner class Joining(private val edges: Set<Edge>) {
        private val lines = mutableMapOf<Edge, Edge>()
        private val tips = mutableMapOf<Vertex, Vertex>()
        private val rims = mutableMapOf<Edge, Coedge>()

        fun placed(was: Face, now: Face): Boolean {
            val a = was.loops.flatMap { it.coedges }.singleOrNull { it.edge in rim } ?: return false
            val b = now.loops.flatMap { it.coedges }.singleOrNull { it.edge in edges } ?: return false
            rims[a.edge] = if (a.forward) b else b.reversed()
            return tips.getOrPut(a.startVertex) { b.startVertex } === b.startVertex &&
                tips.getOrPut(a.endVertex) { b.endVertex } === b.endVertex
        }

        fun changed(was: Face, now: Face): Face? {
            val loops = was.loops.map { loop -> Loop(loop.coedges.map { along(it) ?: return null }) }
            return Face(now.surface, was.forward, loops, was.name, was.origins)
        }

        private fun along(use: Coedge): Coedge? {
            val edge = use.edge
            rims[edge]?.let { return if (use.forward) it else it.reversed() }
            val a = tips[edge.startVertex]
            val b = tips[edge.endVertex]
            return when {
                a == null && b == null -> use
                a != null && b != null -> null
                else -> Coedge(lines.getOrPut(edge) { extended(edge, a, b) ?: return null }, use.forward)
            }
        }

        private fun extended(edge: Edge, a: Vertex?, b: Vertex?): Edge? {
            val line = edge.curve as? Line ?: return null
            val point = (a ?: b ?: return null).position
            val parameter = line.parameter(point)
            val placed = line.point(parameter).distanceTo(point) <= tolerance.linear
            val start = if (a == null) edge.start else parameter
            val end = if (b == null) edge.end else parameter
            if (!placed || !(start < end)) return null
            return Edge(line, start, end, a ?: edge.startVertex, b ?: edge.endVertex)
        }
    }

    companion object {
        fun held(source: Face, cap: Face, local: Set<Face>, tolerance: Tolerance): ConeBand? {
            val sides = local - cap
            if (sides.size != cap.edges.size || sides.none { it.surface is BSplineSurface }) return null
            val ruled = sides.mapNotNull { it.surface as? Ruled }
            val equal = sides.all { it.surface is Ruled || it.surface is BSplineSurface || it.surface is Cone }
            val spines = source.edges.mapTo(linkedSetOf()) { it.curve }
            val supported = ruled.isNotEmpty() && ruled.all { it.projectsTo(cap.surface, spines) }
            return if (equal && supported) ConeBand(cap, sides, tolerance) else null
        }

        private fun Ruled.projectsTo(surface: Surface, spines: Set<Curve>): Boolean {
            val bottom = first as? ContactCurve ?: return false
            val top = second as? ContactCurve ?: return false
            return top.surface == surface && top.spine === bottom.spine && top.spine in spines
        }
    }
}
