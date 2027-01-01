package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

// The bore clips one end of the last ruling. The rest ends on a plane through the original corner.
internal fun Corners.splitChamferEnd(vertex: Vertex, end: Ending, turns: List<Turn>, faces: List<Face>): Joint? {
    if (!end.flat || turns.size != CORNER_FACES || faces.size != CORNER_FACES) return null
    if (faces.any { it.surface !is Cylinder || it.forward }) return null
    val band = end.surface as? Ruled ?: return null
    if (band.first !is NormalFoot || band.second !is NormalFoot) return null
    val bore = faces.singleOrNull { it !== end.first && it !== end.second } ?: return null
    return outcomeOf { splitAtBore(vertex, end, turns, bore, band) }.orNull()
}

private fun Corners.splitAtBore(vertex: Vertex, end: Ending, turns: List<Turn>, bore: Face, band: Ruled): Joint? {
    val start = end.edge.startVertex === vertex
    val at = if (start) end.edge.start else end.edge.end
    val first = bore.surface.signedDistance(band.first.point(at)) < -tolerance.linear
    val inside = if (first) 0.0 else 1.0
    val outside = 1.0 - inside
    val cut = if (first) end.first else end.second
    val left = if (first) end.second else end.first
    val rail = end.contactOn(left)
    val u = lastRuling(end.edge, rail, at)
    fun point(v: Double) = band.point(Vec2(u, v))
    val gap = OfNumber { bore.surface.signedDistance(point(it)) }
    val crossed = gap(inside) < -tolerance.linear && gap(outside) > tolerance.linear
    val tip = Vertex(point(outside))
    val alongEdge = end.edge.curve.derivative(u)
    val onRail = rail.point(rail.parameter(tip.position)).distanceTo(tip.position) <= tolerance.linear
    if (!crossed || !onRail || (rail.derivative(u) dot alongEdge) <= 0.0) return null
    val v = monotoneRoot(gap, 0.0, 1.0)
    val hit = Vertex(point(v))
    val across = SectionAcross(band, bore.surface, u, v, inside)
    val stop = Vertex(across.point(1.0))
    val beside = between(turns, cut, bore)
    val met = beside.distanceTo(stop.position) <= fit.linear && hit.position.distanceTo(across.point(0.0)) <= tolerance.linear
    if (!met) return null
    val normal = if (u == at) alongEdge.normalized() else cornerNormal(vertex, tip, hit, alongEdge)
    val plane = Plane(Frame.fromZ(vertex.position, normal))
    fun side(face: Face, to: Vertex): Edge {
        val ends = listOf(vertex.position, to.position)
        val curve = sectionNear(plane, face.surface, vertex.position, end.size, tolerance, ends)
        return along(curve, vertex, to, vertex.position)
    }
    val onWall = side(left, tip)
    val onBore = side(bore, hit)
    val opening = Edge(across, 0.0, 1.0, hit, stop)
    val last = segment(tip, hit)
    val loop = closedLoop(listOf(onWall, onBore, last), plane, start)
    val cap = Face(plane, start, listOf(loop), cornerName(listOf(left, cut, bore)))
    return Joint(
        ends = mapOf(beside to stop, between(turns, left, bore) to vertex),
        contacts = mapOf((end.edge to left) to tip, (end.edge to cut) to stop),
        links = mapOf(bore to listOf(onBore, opening), left to listOf(onWall)),
        blendEnds = mapOf(end.edge to listOf(last, opening)),
        corners = listOf(cap),
    )
}

// A folding rail returns to its tip. Use the earlier normal section only if it reaches the same tip within the file's fit.
private fun Corners.lastRuling(edge: Edge, rail: Curve, at: Double): Double {
    if ((rail.derivative(at) dot edge.curve.derivative(at)) > 0.0) return at
    val tip = rail.point(at)
    val u = rail.parameter(tip)
    val inside = u > minOf(edge.start, edge.end) && u < maxOf(edge.start, edge.end)
    return if (inside && rail.point(u).distanceTo(tip) <= fit.linear) u else at
}

private fun cornerNormal(vertex: Vertex, tip: Vertex, hit: Vertex, alongEdge: Vec3): Vec3 {
    val n = ((tip.position - vertex.position) cross (hit.position - vertex.position)).normalized()
    return if ((n dot alongEdge) > 0.0) n else -n
}
