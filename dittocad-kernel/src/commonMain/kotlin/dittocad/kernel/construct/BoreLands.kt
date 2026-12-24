package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.hypot

internal class BoreLands(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    private class End(val rim: Edge, val floor: Face, val level: Double)

    fun floor(lands: List<Face>, bore: Cylinder, wall: Double): Double? {
        if (lands.size < 2) return null
        val stops = lands.map { end(it, bore) ?: return null }
        val floor = stops.first().floor
        if (stops.any { it.floor !== floor }) return null
        val rims = stops.mapTo(mutableSetOf()) { it.rim }
        val outline = floor.loops.singleOrNull { loop -> loop.coedges.any { it.edge in rims } } ?: return null
        val edges = outline.coedges.map { it.edge }
        val gaps = edges.filterNot { it in rims }
        val complete = gaps.size == rims.size && edges.count { it in rims } == rims.size
        return stops.first().level.takeIf { complete && gaps.all { gap(it, bore, wall) } }
    }

    private fun end(land: Face, bore: Cylinder): End? {
        if (land.forward || land.name in open) return null
        val rims = land.edges.filter { it.curve is Circle }
        if (rims.size != 2 || rims.any { !onBore(it.curve as Circle, bore) }) return null
        val axis = bore.frame.z
        val centres = rims.map { (it.curve as Circle).frame.origin }
        return rims.mapIndexedNotNull { i, edge ->
            val floor = incident(edge).singleOrNull { it !== land && it.name !in open } ?: return@mapIndexedNotNull null
            val plane = floor.surface as? Plane ?: return@mapIndexedNotNull null
            val past = centres[1 - i] - centres[i]
            val facesBore = (floor.normalAtMiddleOf(edge) dot past) > fit.linear
            val level = (centres[i] - bore.frame.origin) dot axis
            End(edge, floor, level).takeIf { facesBore && (plane.frame.z cross axis).length <= fit.angular }
        }.singleOrNull()
    }

    private fun onBore(arc: Circle, bore: Cylinder): Boolean = abs(arc.radius - bore.radius) <= fit.linear &&
        bore.frame.offAxis(arc.frame.origin) <= fit.linear && (arc.frame.z cross bore.frame.z).length <= fit.angular

    // The control hull bounds both the chordwise distance to the nearer land and the distance off the chord.
    private fun gap(edge: Edge, bore: Cylinder, wall: Double): Boolean {
        val spline = edge.curve as? BSplineCurve ?: return false
        if (spline.weights?.any { it <= 0.0 } == true) return false
        val from = edge.startVertex.position
        val to = edge.endVertex.position
        if (abs(bore.signedDistance(from)) > fit.linear || abs(bore.signedDistance(to)) > fit.linear) return false
        return narrow(spline, edge, bore, wall)
    }

    private fun narrow(spline: BSplineCurve, edge: Edge, bore: Cylinder, wall: Double): Boolean {
        val from = edge.startVertex.position
        val to = edge.endVertex.position
        val width = from.distanceTo(to)
        if (width <= fit.linear) return false
        val chord = (to - from) / width
        val middle = (from + to) * 0.5
        val half = width / 2
        val along = spline.points.maxOf { abs((it - middle) dot chord) }
        val across = spline.points.maxOf { ((it - middle) cross chord).length }
        val inside = spline.points.all { bore.signedDistance(it) <= fit.linear }
        return inside && hypot(maxOf(half, along - half), across) < wall - fit.linear
    }
}
