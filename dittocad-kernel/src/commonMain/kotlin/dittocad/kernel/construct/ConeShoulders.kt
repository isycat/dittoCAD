package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.spanAlong
import kotlin.math.abs

internal class ConeShoulders(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    class Section(val plane: Face, val outline: Profile)

    fun section(faces: List<Face>, cone: Cone, wall: Profile, thickness: Double): Section? {
        if (faces.any { !it.forward || it.name in open }) return null
        val points = corners(wall) ?: return null
        val candidates = faces.flatMap(::feet).distinct().map { Shoulder(it, cone, thickness, fit) }
        return candidates.singleOrNull { it.crosses(points) }?.section(faces, points)
    }

    private fun corners(wall: Profile): List<Vec2>? {
        val path = wall.outer as? ProfileLoop.Path ?: return null
        val sides = 4
        if (path.segments.size != sides || wall.holes.isNotEmpty()) return null
        return path.segments.takeIf { it.all { segment -> segment is Segment.LineTo } }?.map { it.end }
    }

    private fun feet(face: Face) = face.loops.flatMap { loop -> loop.coedges.mapNotNull { foot(face, it) } }

    private fun foot(face: Face, use: Coedge): Face? {
        val edge = use.edge
        if (edge.curve is Line || edge.curve is Circle) return null
        val flat = incident(edge).singleOrNull { it !== face && it.surface is Plane && it.name !in open } ?: return null
        val tangent = edge.curve.derivative((edge.start + edge.end) / 2.0)
        val inward = face.normalAtMiddleOf(edge) cross (if (use.forward) tangent else -tangent)
        return flat.takeIf { (it.normalAtMiddleOf(edge) dot inward) > fit.angular * inward.length }
    }

    private class Shoulder(private val flat: Face, private val cone: Cone, private val thickness: Double, private val fit: Tolerance) {
        private val plane = (flat.surface as Plane).frame
        private val out = if (flat.forward) plane.z else -plane.z
        private val along = cone.frame.z dot out
        private val across = (cone.frame.z cross out).length
        private val base = (cone.frame.origin - plane.origin) dot out

        fun crosses(points: List<Vec2>): Boolean {
            if (across <= fit.angular || abs(along) <= abs(cone.slope) * across + fit.angular) return false
            val end = points.minBy { it.y * along }.y
            val radius = cone.radius + cone.slope * end
            return abs(base + along * end) <= radius * across + fit.linear
        }

        fun section(faces: List<Face>, points: List<Vec2>): Section? {
            val end = points.minBy { it.y * along }.y
            val (rim, far) = points.partition { it.y == end }
            if (rim.size != 2 || !standsClear(far)) return null
            val radius = cone.radius + cone.slope * end
            val reach = rim.maxOf { abs(it.x - radius) } * across
            val floor = (plane.origin dot out) - thickness + reach + fit.linear
            return if (faces.all { above(it, floor) }) extended(points, end, rim.maxOf { it.x }) else null
        }

        private fun above(face: Face, floor: Double) = face.spanAlong(out)?.let { it.start > floor } == true

        private fun standsClear(far: List<Vec2>) = far.all { base + it.y * along - it.x * across + thickness > fit.linear }

        // At the furthest point of the end circle the signed distance changes at along + slope * across.
        private fun extended(points: List<Vec2>, end: Double, outer: Double): Section? {
            val speed = along + cone.slope * across
            val height = base + along * end + outer * across + thickness
            if (height <= fit.linear) return null
            val step = -(height + thickness) / speed
            val top = points.map { if (it.y == end) Vec2(it.x + cone.slope * step, end + step) else it }
            return top.takeIf { it.all { p -> p.x > fit.linear } }?.let { Section(flat, Profile.polygon(it)) }
        }
    }
}
