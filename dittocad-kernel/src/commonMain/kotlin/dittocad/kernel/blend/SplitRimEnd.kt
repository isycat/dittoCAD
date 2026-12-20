package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.max

// Where the surface stopping the chamfer also contains the rim, the cap splits that rim instead of adding a second arc.
internal class SplitRimEnd(private val vertex: Vertex, private val ending: Ending, private val corners: Corners) {
    private val tolerance = corners.tolerance
    private val flankFirst = ending.first.surface is BSplineSurface
    private val flank = if (flankFirst) ending.first else ending.second
    private val wall = if (flankFirst) ending.second else ending.first

    fun made(fan: List<Pair<Face, Edge>>, last: Edge): Joint? {
        if (!ending.flat || fan.size != 2) return null
        if (flank.surface !is BSplineSurface || wall.surface !is Cone) return null
        val first = fan.first()
        val second = fan.last().first to last
        val (cutter, side) = if (flankFirst) first else second
        val (base, rim) = if (flankFirst) second else first
        return outcomeOf { clip(cutter, side, base, rim) }.orNull()
    }

    private fun clip(cutter: Face, side: Edge, base: Face, rim: Edge): Joint? {
        val ruled = ending.surface as? Ruled ?: return null
        val circle = rim.curve as? Circle ?: return null
        val stop = cutter.surface as? Cone ?: return null
        if (rim.isClosed || !contains(stop, circle)) return null
        val across = SectionAcross(ruled, stop, ruled.first.parameter(vertex.position), 0.0, 1.0)
        val cut = Cut(across, cutter, base, rim)
        return cut.join(side, stop, circle)
    }

    private inner class Cut(across: SectionAcross, val cutter: Face, val base: Face, val rim: Edge) {
        private val a = Vertex(across.point(0.0))
        private val b = Vertex(across.point(1.0))
        private val near = if (flankFirst) a else b
        private val far = if (flankFirst) b else a
        private val cap = Edge(across, 0.0, 1.0, a, b)

        fun join(side: Edge, stop: Cone, circle: Circle): Joint? {
            if (!fits(rim, far, tolerance.linear) || !onBoth(near, stop)) return null
            val renewed = if (fits(side, near, corners.fit.linear)) null else retraced(side, stop, near) ?: return null
            val keep = remaining(rim, circle, far)
            val links = mapOf(cutter to listOf(cap, keep), base to listOf(keep))
            return Joint(
                ends = if (renewed == null) mapOf(side to near, rim to far) else mapOf(rim to far),
                gone = if (renewed == null) emptySet() else setOf(side),
                contacts = mapOf((ending.edge to ending.first) to a, (ending.edge to ending.second) to b),
                links = if (renewed == null) links else links + mapOf(cutter to listOf(cap, keep, renewed), flank to listOf(renewed)),
                blendEnds = mapOf(ending.edge to listOf(cap)),
            )
        }
    }

    // An imported edge may miss the two surfaces it bounds. Follow their intersection from the exact contact.
    private fun retraced(side: Edge, stop: Cone, near: Vertex): Edge? {
        val contact = ending.contactOn(flank) as? NormalFoot
        val continued = side.curve is Line && contact != null && contact.surface !== flank.surface
        if ((!continued && side.curve !is BSplineCurve) || !inside(side, near)) return null
        val old = if (side.startVertex === vertex) side.endVertex else side.startVertex
        val a = near.position
        val b = old.position
        val seam = sectionNear(stop, flank.surface, a, a.distanceTo(b), tolerance, listOf(a, b), followed = true)
        val u = seam.parameter(a)
        val v = seam.parameter(b)
        if (abs(u - v) <= tolerance.linear || seam.point(u).distanceTo(a) > tolerance.linear) return null
        val made = if (u < v) Edge(seam, u, v, near, old) else Edge(seam, v, u, old, near)
        val patch = flank.surface
        val inherited = max(abs(stop.signedDistance(b)), patch.point(patch.parameters(b)).distanceTo(b))
        return made.takeIf { it.endGap <= inherited + tolerance.linear && follows(side, it, old) }
    }

    private fun inside(edge: Edge, tip: Vertex): Boolean {
        val t = edge.parameterOf(tip.position)
        return t > edge.start && t < edge.end && tip.position.distanceTo(vertex.position) > tolerance.linear
    }

    private fun follows(before: Edge, after: Edge, old: Vertex): Boolean {
        fun away(edge: Edge) = if (edge.startVertex === old) edge.curve.derivative(edge.start) else -edge.curve.derivative(edge.end)
        return (away(before) dot away(after)) > 0.0
    }

    private fun contains(stop: Cone, circle: Circle): Boolean = (circle.frame.z cross stop.frame.z).length <= tolerance.angular &&
        stop.frame.offAxis(circle.frame.origin) <= tolerance.linear &&
        abs(stop.signedDistance(vertex.position)) <= tolerance.linear

    private fun fits(edge: Edge, at: Vertex, width: Double): Boolean {
        val parameter = edge.parameterOf(at.position)
        return parameter > edge.start && parameter < edge.end &&
            edge.curve.point(parameter).distanceTo(at.position) <= width &&
            at.position.distanceTo(vertex.position) > tolerance.linear
    }

    private fun onBoth(at: Vertex, stop: Cone): Boolean {
        val patch = flank.surface
        val point = at.position
        return abs(stop.signedDistance(point)) <= tolerance.linear &&
            patch.point(patch.parameters(point)).distanceTo(point) <= tolerance.linear
    }

    private fun remaining(rim: Edge, circle: Circle, far: Vertex): Edge {
        val split = rim.parameterOf(far.position)
        return if (vertex === rim.startVertex) Edge(circle, rim.start, split, vertex, far) else Edge(circle, split, rim.end, far, vertex)
    }
}
