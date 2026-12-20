package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.geometry.crossingBend
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.spanAlong
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal class BallRace(
    private val body: Body,
    private val edge: Edge,
    private val radius: Double,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val first = listOf(edge.startVertex, edge.endVertex)
    private val epsilon = tolerance.linear

    private class Stop(val v: Vertex, val face: Face, val loop: Loop, val rim: Edge)

    private fun stop(ring: Face, v: Vertex): Stop? {
        val rim = ring.edges.singleOrNull {
            it !== edge && (it.startVertex === v || it.endVertex === v) && it.curve is Circle
        } ?: return null
        val face = body.facesOn(rim).singleOrNull { it !== ring && it.surface is Cylinder } ?: return null
        return face.loops.singleOrNull { path -> path.coedges.any { it.edge === rim } }?.let { Stop(v, face, it, rim) }
    }

    private inner class Joint(val ring: Face, val ball: Face, val stops: List<Stop>) {
        private val torus = ring.surface as Torus
        private val sphere = ball.surface as Sphere
        private val seat = stops.first().face.surface as Cylinder
        private val major = torus.major
        private val minor = torus.minor
        private val pathRadius = minor - radius
        private val ballRadius = sphere.radius + radius
        private val cylinder = seat.radius
        private val offset = cylinder - major
        private val side = if (offset > 0) 1.0 else -1.0
        private val o = torus.frame.origin
        private val axis = torus.frame.z
        private val x = (sphere.frame.origin - o).normalized()
        private val y = (axis cross x).let { if ((it dot (edge.midpoint - o)) < 0.0) -it else it }
        private val z = sqrt(minor * minor - offset * offset)

        private fun aligned(stop: Stop): Boolean {
            val tube = stop.face.surface as Cylinder
            val gap = ((tube.frame.origin - o) cross axis).length
            val coaxial = (tube.frame.z cross axis).length <= tolerance.angular && gap <= epsilon
            val start = stop.v.position - o
            val depth = abs(abs(start dot axis) - z) <= epsilon && (start dot y) > epsilon
            return coaxial && depth && abs(tube.radius - cylinder) <= epsilon && stop.face.forward == (side < 0)
        }

        private fun valid(): Boolean {
            val centre = abs(axis dot x) <= tolerance.angular && abs(sphere.frame.origin.distanceTo(o) - major) <= epsilon
            val opposite = ((first.first().position - o) dot axis) * ((first.last().position - o) dot axis) < 0.0
            val bodySide = stops.first().face !== stops.last().face && opposite && sphere.radius > minor
            val possible = abs(offset) < minor && abs(offset) > epsilon && minor < major && pathRadius > epsilon
            return stops.all(::aligned) && centre && bodySide && possible
        }

        private fun chordAngle(square: Double, outer: Double, inner: Double) = 2.0 * asin(sqrt(square / ((2.0 * outer) * (2.0 * inner))))

        private fun angle(outer: Double, inner: Double, distance: Double) =
            chordAngle(distance * distance - (outer - inner) * (outer - inner), outer, inner)

        private fun point(distance: Double, turn: Double) = o + (x * cos(turn) + y * sin(turn)) * distance

        private fun turn(distance: Double) = chordAngle(ballRadius * ballRadius - pathRadius * pathRadius, major, distance)

        private fun station(s: Stop): Vertex {
            val h = (s.v.position - o) dot axis
            val rho = major + pathRadius * offset / minor
            return Vertex(point(cylinder, turn(rho)) + axis * h)
        }

        // The rolling centre stays on the torus of minor radius pathRadius. Its azimuth is turn(rho).
        private fun reachesCylinder(): Boolean {
            val far = major + pathRadius
            val near = major - pathRadius
            val high = turn(near)
            val sphereStop = angle(major, cylinder, sphere.radius)
            val bridge = turn(far) - asin(radius / cylinder) - sphereStop
            val disc = (ballRadius * ballRadius - pathRadius * pathRadius) / 2.0
            val slope = sin(high) / (1.0 + cos(high))
            // The ball reaches the cylinder before a quarter turn, and reaches the sphere after it.
            val crosses = if (side > 0) sqrt(far * far + radius * radius) < cylinder else near - radius * slope > cylinder
            return high < PI / 2 && bridge > tolerance.angular && crosses && pathRadius * near > disc &&
                side * (cylinder * cylinder + sphere.radius * sphere.radius - major * major) > 0.0
        }

        private fun box(): List<Vec3> {
            val tip = major + side * minor
            val high = turn(major - pathRadius)
            val lo = minOf(tip, cylinder) * cos(high)
            val hi = maxOf(tip, cylinder)
            return listOf(lo, hi).flatMap { along ->
                listOf(0.0, hi * sin(high)).flatMap { across ->
                    listOf(-minor, minor).map { height -> o + x * along + y * across + axis * height }
                }
            }
        }

        private fun outside(face: Face, corners: List<Vec3>): Boolean {
            val tube = face.surface as? Cylinder
            if (tube != null && corners.all { tube.frame.offAxis(it) < tube.radius - epsilon }) return true
            return listOf(axis, x, y).any { d ->
                val span = face.spanAlong(d)
                val from = span?.start ?: -face.extent.reachAlong(Vec3.ZERO, -d)
                val to = span?.endInclusive ?: face.extent.reachAlong(Vec3.ZERO, d)
                corners.all { (it dot d) < from - epsilon } || corners.all { (it dot d) > to + epsilon }
            }
        }

        private fun clear(): Boolean {
            val known = listOf(ball, ring) + stops.map(Stop::face)
            val corners = box()
            return meeting(Aabb.of(corners), epsilon).all { it in known || outside(it, corners) }
        }

        private fun retained(stop: Stop, added: Vertex): Edge? {
            val rim = stop.rim
            val t = rim.curve.parameter(added.position)
            val u = wrapped(t, rim.start, TWO_PI)
            val startsHere = rim.startVertex === stop.v
            val from = if (startsHere) rim.start else rim.end
            val tangent = rim.curve.derivative(from) * (if (startsHere) 1.0 else -1.0)
            val span = minOf(u - rim.start, rim.end - u)
            if (span <= tolerance.angular || abs(u - from) >= PI || (tangent dot y) <= 0.0) return null
            if (rim.curve.point(u).distanceTo(added.position) > epsilon) return null
            return if (startsHere) {
                Edge(rim.curve, u, rim.end, added, rim.endVertex)
            } else {
                Edge(rim.curve, rim.start, u, rim.startVertex, added)
            }
        }

        private fun joined(short: List<Edge>, foot: Edge, back: Edge): Face {
            val anchor = stops.first().loop.coedges.first { it.edge !== stops.first().rim }
            val rest = stops.flatMap { s -> s.loop.coedges.map { it.edge }.filter { it !== s.rim } }
            val outer = stops.flatMap { s -> s.face.loops.filter { it !== s.loop } }
            val support = stops.first().face
            val path = closedLoop(rest + short + listOf(foot, back), seat, !support.forward)
            val loop = if (path.coedges.single { it.edge === anchor.edge }.forward == anchor.forward) path else path.reversed()
            return Face(seat, support.forward, outer + loop, support.name, support.origins + stops.last().face.origins)
        }

        private fun result(short: List<Edge>, patch: Face, rail: Edge, foot: Edge, back: Edge): Body {
            val old = stops.map(Stop::rim) + edge
            val kept = ring.edges.filterNot { it in old }
            val around = closedLoop(kept + short + rail, torus, ring.forward)
            val groove = ring.withLoops(listOf(around))
            val loops = ball.loops.map { loop ->
                if (loop.coedges.none { it.edge === edge }) {
                    loop
                } else {
                    Loop(
                        loop.coedges.map { use ->
                            if (use.edge !== edge) use else Coedge(back, back.startVertex === use.startVertex)
                        },
                    )
                }
            }
            val changed = ball.withLoops(loops)
            val support = joined(short, foot, back)
            val changes = mapOf(
                ring to listOf(groove),
                ball to listOf(changed),
                stops.first().face to listOf(support),
                stops.last().face to emptyList(),
            )
            return carriedBody(body, changes, listOf(patch))
        }

        private inner class Rolling(private val points: List<Vertex>, private val short: List<Edge>) {
            private val at = major + side * pathRadius
            private val theta = turn(at)
            private val seed = point(at, theta)
            private val contact = point(major + side * minor, theta)
            private val end = point(cylinder, theta - angle(cylinder, at, radius))
            private val near = point(cylinder, angle(major, cylinder, sphere.radius))
            private val region = Aabb.of((points + first).map { it.position } + listOf(seed, contact, end, near)).grown(radius)

            private fun sweep(pipe: Pipe, rail: Edge, name: String): Body? {
                val rim = branchNear(seat, pipe, end, region) ?: return null
                val cut = branchNear(sphere, seat, near, region) ?: return null
                val foot = along(rim, points.first(), points.last(), end)
                val back = along(cut, first.first(), first.last(), near)
                val loop = closedLoop(listOf(rail, foot), pipe, false)
                val label = listOf(ring, ball).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
                val patch = Face(pipe, false, listOf(loop), FaceName(label))
                return result(short, patch, rail, foot, back)
            }

            fun blend(name: String): Body? {
                val rolling = torus.copy(minor = pathRadius)
                val around = sphere.copy(radius = ballRadius)
                if (radius * rolling.crossingBend(around) >= 1.0) return null
                val path = branchNear(rolling, around, seed, region.grown(minor)) ?: return null
                val rail = along(footOf(path, torus, tolerance), points.first(), points.last(), contact, seed)
                return sweep(Pipe(path, radius, torus, -PI), rail, name)
            }
        }

        fun built(name: String): Body? {
            if (!valid() || !reachesCylinder() || !clear()) return null
            val points = stops.map(::station)
            val short = stops.zip(points) { s, v -> retained(s, v) ?: return null }
            return Rolling(points, short).blend(name)?.takeIf { BodyCheck.findingsSince(it, listOf(body), tolerance).isEmpty() }
        }
    }

    fun made(name: String): Body? = outcomeOf {
        val faces = body.facesOn(edge)
        val ring = faces.singleOrNull { !it.forward && it.surface is Torus && it.loops.size == 1 } ?: return@outcomeOf null
        val ball = faces.singleOrNull { it.forward && it.surface is Sphere } ?: return@outcomeOf null
        val stops = first.map { stop(ring, it) ?: return@outcomeOf null }
        Joint(ring, ball, stops).built(name)
    }.orNull()
}
