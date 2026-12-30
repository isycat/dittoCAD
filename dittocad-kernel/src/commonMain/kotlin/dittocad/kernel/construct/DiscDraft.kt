package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.WorkCounted
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.anyFaceHoldingMeeting
import dittocad.kernel.topology.carriedBody

internal val discRims = WorkCounted()

/** A closed wall between two parallel discs keeps a full section, even when the new wall misses both old discs. */
internal fun Body.draftedBetweenDiscs(wall: Face, angle: Double, neutral: Frame, tolerance: Tolerance): Body? {
    if (wall.surface !is Cylinder && wall.surface !is Cone) return null
    if (!wall.forward || wall.loops.size != 2 || !bounded) return null
    val (low, high) = wall.loops.map { discOn(wall, it, neutral, tolerance) ?: return null }.sortedBy(Disc::height)
    if ((low.outward dot neutral.z) >= 0.0 || (high.outward dot neutral.z) <= 0.0) return null
    val move = DraftMove(setOf(wall.name), angle, neutral, tolerance)
    val surface = (outcomeOf { move.surfaceOf(wall) }.orNull() as? BSplineSurface)
        ?.takeIf { it.rulesBetween(low.height, high.height, neutral, tolerance) } ?: return null
    val forward = move.forwardOf(wall)
    val bottom = surface.rimAt(low.height, neutral)
    val top = surface.rimAt(high.height, neutral)
    val side = Face(surface, forward, listOf(tubeLoop(bottom, top).let { if (forward) it else it.reversed() }), wall.name, wall.origins)
    fun disc(old: Face, edge: Edge, up: Boolean) =
        Face(old.surface, old.forward, listOf(Loop(listOf(Coedge(edge, up)))), old.name, old.origins)
    val changed = mapOf(
        low.cap to listOf(disc(low.cap, bottom, !forward)),
        high.cap to listOf(disc(high.cap, top, forward)),
        wall to listOf(side),
    )
    if (anyFaceHoldingMeeting(side.bounds, tolerance.linear) { it !in changed }) return null
    return carriedBody(this, changed, emptyList()).takeIf { BodyCheck.soundSince(it, listOf(this), tolerance) }
}

/** A flat [cap] a closed wall ends at, [height] up the neutral plane's normal. */
private class Disc(val cap: Face, val height: Double) {
    val outward get() = cap.normalAt(cap.edges.single().midpoint)
}

private fun Body.discOn(wall: Face, loop: Loop, neutral: Frame, tolerance: Tolerance): Disc? {
    val rim = loop.coedges.singleOrNull()?.edge ?: return null
    if (!rim.isClosed || rim.curve !is Ellipse) return null
    discRims.add()
    val cap = facesOn(rim).singleOrNull { it !== wall } ?: return null
    val plane = cap.surface as? Plane ?: return null
    val flat = (plane.frame.z cross neutral.z).length <= tolerance.angular && cap.edges.singleOrNull() === rim
    return if (flat) Disc(cap, (plane.frame.origin - neutral.origin) dot neutral.z) else null
}

/** Whether each ruling climbs along the neutral plane's normal, the surface closes, and it covers heights [low] to [high]. */
private fun BSplineSurface.rulesBetween(low: Double, high: Double, neutral: Frame, tolerance: Tolerance): Boolean {
    val ruled = degreeV == 1 && net.first().size == 2 && weights == null
    if (!ruled || net.any { (a, b) -> ((b - a) dot neutral.z) <= tolerance.linear }) return false
    val (from, to) = net.first().map { (it - neutral.origin) dot neutral.z }
    return low >= from && high <= to && net.first().zip(net.last()).all { (a, b) -> a.distanceTo(b) <= tolerance.linear }
}

private fun BSplineSurface.rimAt(height: Double, neutral: Frame): Edge {
    val points = net.map { (a, b) ->
        val h = height - ((a - neutral.origin) dot neutral.z)
        a + (b - a) * (h / ((b - a) dot neutral.z))
    }
    val curve = BSplineCurve(degreeU, knotsU, points)
    val start = Vertex(points.first())
    return Edge(curve, curve.from, curve.to, start, start)
}

private fun tubeLoop(bottom: Edge, top: Edge): Loop {
    val (start, end) = bottom.startVertex to top.startVertex
    val along = end.position - start.position
    val seam = Edge(Line(start.position, along.normalized()), 0.0, along.length, start, end)
    return Loop(listOf(Coedge(bottom, true), Coedge(seam, true), Coedge(top, false), Coedge(seam, false)))
}
