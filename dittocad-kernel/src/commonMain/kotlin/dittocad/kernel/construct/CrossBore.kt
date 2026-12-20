package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

internal class CrossBore(
    private val body: Body,
    private val seed: Face,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val gap = tolerance.linear

    fun widened(distance: Double): Body? {
        val bore = seed.surface as? Cylinder ?: return null
        if (seed.forward || distance >= -gap) return null
        if (seed.edges.size != 2 || seed.loops.size != 2) return null
        val entrance = seed.edges.singleOrNull { it.curve is Circle } ?: return null
        val base = body.facesOn(entrance).singleOrNull { it !== seed && it.surface is Plane } ?: return null
        val exit = seed.edges.single { it !== entrance }
        val bed = body.facesOn(exit).singleOrNull { it !== seed && !it.forward } ?: return null
        val channel = bed.surface as? Cylinder ?: return null
        val perpendicular = abs(bore.frame.z dot channel.frame.z) <= tolerance.angular
        return if (perpendicular) Shift(bore.copy(radius = bore.radius - distance), entrance, exit, base, bed).cut(channel) else null
    }

    private inner class Shift(val target: Cylinder, val entrance: Edge, val exit: Edge, val base: Face, val bed: Face) {
        private val circle = entrance.curve as Circle
        private val radius = target.radius
        private val origin = circle.frame.origin
        private val rim by lazy {
            val changed = circle.copy(radius = radius)
            val point = Vertex(changed.point(entrance.start))
            Edge(changed, entrance.start, entrance.end, point, point)
        }

        // The channel's tangent plane meets its straight rim along a chord of the enlarged hole.
        fun cut(channel: Cylinder): Body? {
            val axis = target.frame.z
            val center = origin + axis * ((channel.frame.origin - origin) dot axis)
            if (origin.distanceTo(center) <= channel.radius + gap) return null
            val away = (origin - center).normalized()
            val level = center + away * channel.radius
            val offset = abs((level - channel.frame.origin) dot (away cross channel.frame.z))
            return across(level, away, channel, offset)
        }

        private fun across(level: Vec3, away: Vec3, channel: Cylinder, offset: Double): Body? {
            if (offset + radius >= channel.radius - gap || offset <= circle.radius + gap || offset >= radius - gap) return null
            val seam = bed.edges.singleOrNull { it.curve is Line && it.distanceTo(level) < radius } ?: return null
            val flat = body.facesOn(seam).singleOrNull { it !== bed } ?: return null
            val plane = flat.surface as? Plane ?: return null
            if (abs(plane.signedDistance(level)) > gap || (plane.frame.z cross away).length > tolerance.angular) return null
            val half = sqrt((radius - offset) * (radius + offset))
            return Chord(seam, level, half).joined(channel, flat)
        }

        private fun mouth(loop: Loop) = Loop(loop.coedges.map { if (it.edge === entrance) Coedge(rim, it.forward) else it })

        private inner class Chord(val seam: Edge, val level: Vec3, half: Double) {
            private val line = seam.curve as Line
            private val middle = line.parameter(level)
            private val low = middle - half
            private val high = middle + half
            private val a = Vertex(line.point(low))
            private val b = Vertex(line.point(high))
            private val first by lazy { Coedge(Edge(line, seam.start, low, seam.startVertex, a), true) }
            private val last by lazy { Coedge(Edge(line, high, seam.end, b, seam.endVertex), true) }

            // Select by side of the chord. The longer branch can wrap across the trace's seam.
            private fun between(track: Curve, inside: Boolean): Coedge? {
                val p = track.parameter(a.position)
                val q = track.parameter(b.position)
                val turn = track.period ?: return null
                val span = wrapped(q - p, 0.0, turn)
                val test = track.point(p + span / 2)
                val same = ((test - a.position) dot (level - line.point(middle))) > 0
                return if (same == inside) {
                    Coedge(Edge(track, p, p + span, a, b), true)
                } else {
                    Coedge(Edge(track, q, q + turn - span, b, a), false)
                }
            }

            private fun end(face: Face, arc: Coedge): Face {
                val kept = face.loops.filterNot { it.coedges.singleOrNull()?.edge === exit }
                val pieces = listOf(first, arc, last)
                fun path(use: Coedge) = when {
                    use.edge !== seam -> listOf(use)
                    use.forward -> pieces
                    else -> pieces.asReversed().map { it.reversed() }
                }
                return face.withLoops(kept.map { Loop(it.coedges.flatMap(::path)) })
            }

            fun joined(channel: Cylinder, flat: Face): Body? {
                if (low <= seam.start + gap || high >= seam.end - gap) return null
                val through = intersect(target, channel, tolerance) as? SurfaceIntersection.Curves ?: return null
                val curve = through.curves.singleOrNull { it.point(it.parameter(a.position)).distanceTo(a.position) <= gap } ?: return null
                val length = between(curve, true) ?: return null
                val short = between(Circle(circle.frame.copy(origin = level), radius), false) ?: return null
                val forward = bed.loops.flatMap { it.coedges }.single { it.edge === seam }.forward
                val inside = if (forward) listOf(length.reversed(), short) else listOf(length, short.reversed())
                val loops = seed.loops.map { if (it.coedges.single().edge === exit) Loop(inside) else mouth(it) }
                val next = Face(target, seed.forward, loops, seed.name, seed.origins)
                val changes = mapOf(
                    seed to listOf(next),
                    base to listOf(base.withLoops(base.loops.map(::mouth))),
                    bed to listOf(end(bed, length)),
                    flat to listOf(end(flat, short)),
                )
                if (meeting(next.bounds.union(seed.bounds), gap).any { it !in changes }) return null
                val made = carriedBody(body, changes, emptyList())
                return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
            }
        }
    }
}
