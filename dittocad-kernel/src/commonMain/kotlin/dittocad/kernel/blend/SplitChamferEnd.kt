package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

// One cut reaches the crossing bore. The rest of the last ruling ends on the normal plane of the picked edge.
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
    val u = if (start) end.edge.start else end.edge.end
    fun point(v: Double) = band.point(Vec2(u, v))
    val gap = OfNumber { bore.surface.signedDistance(point(it)) }
    val first = gap(0.0) < -tolerance.linear
    val inside = if (first) 0.0 else 1.0
    val outside = 1.0 - inside
    val crossed = gap(inside) < -tolerance.linear && gap(outside) > tolerance.linear
    val cut = if (first) end.first else end.second
    val left = if (first) end.second else end.first
    val rail = end.contactOn(left)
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
    val plane = Plane(Frame.fromZ(vertex.position, alongEdge.normalized()))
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
