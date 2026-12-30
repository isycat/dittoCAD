package dittocad.kernel.topology

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.spans
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.distanceTo
import dittocad.kernel.math.nearest
import dittocad.kernel.math.nearestPairs
import dittocad.kernel.math.whereWithin

data class SurfaceGap(val from: Vec3, val to: Vec3) {
    val distance = from.distanceTo(to)
}

class SurfaceClearance(private val tolerance: Tolerance = Tolerance.DEFAULT) {
    var measured = 0
        private set

    fun between(first: SolidIndex, second: SolidIndex, at: Transform, otherAt: Transform): SurfaceGap? {
        var best: SurfaceGap? = null
        val limit = { best?.distance ?: Double.POSITIVE_INFINITY }
        first.boxes.nearestPairs(second.boxes, at.inverse() after otherAt, limit) { i, j ->
            val a = first.solids[i]
            val b = second.solids[j]
            val one = a.placed(at)
            val other = b.placed(otherAt)
            val bound = if (one.bounds.overlaps(other.bounds)) Double.POSITIVE_INFINITY else limit()
            val found = between(one.body, other.body, one.at, other.at, bound) ?: return@nearestPairs
            best = when {
                one.contains(found.to, tolerance) -> SurfaceGap(found.to, found.to)
                other.contains(found.from, tolerance) -> SurfaceGap(found.from, found.from)
                found.distance < limit() -> found
                else -> best
            }
        }
        return best
    }

    fun between(
        first: Body,
        second: Body,
        at: Transform = Transform.IDENTITY,
        otherAt: Transform = Transform.IDENTITY,
        limit: Double = Double.POSITIVE_INFINITY,
    ): SurfaceGap? {
        val into = at.inverse() after otherAt
        var best: SurfaceGap? = null
        first.faceTree.nearestPairs(second.faceTree, into, { best?.distance ?: limit }) { i, j ->
            measured++
            val one = Patch(first.faces[i], Transform.IDENTITY)
            val other = Patch(second.faces[j], into)
            val gap = nearest(one, other)
            if (gap.distance < (best?.distance ?: limit)) best = gap
        }
        return best?.let { SurfaceGap(at.point(it.from), at.point(it.to)) }
    }

    private fun nearest(a: Patch, b: Patch): SurfaceGap {
        val bound = a.box.distanceTo(b.box)
        var best = settle(a, b, a.foot(b.box.center))
        fun reached(): Boolean {
            if (best.distance <= bound + tolerance.linear) return true
            val axis = (best.to - best.from) / best.distance
            val high = a.furthest(axis) ?: return false
            val low = b.furthest(-axis) ?: return false
            return -low - high >= best.distance - tolerance.linear
        }
        if (reached()) return best
        val forward = a.starts(b, best.distance).map { settle(a, b, it) }
        val backward = b.starts(a, best.distance).map { start ->
            val gap = settle(b, a, start)
            SurfaceGap(gap.to, gap.from)
        }
        for (gap in forward + backward) {
            if (gap.distance >= best.distance) continue
            best = gap
            if (reached()) break
        }
        return best
    }

    private fun settle(a: Patch, b: Patch, start: Vec3): SurfaceGap {
        var gap = SurfaceGap(start, b.foot(start))
        while (gap.distance > tolerance.linear) {
            val p = a.foot(gap.to)
            val next = SurfaceGap(p, b.foot(p))
            if (next.distance >= gap.distance) return gap
            if (p.distanceTo(gap.from) <= tolerance.linear && next.to.distanceTo(gap.to) <= tolerance.linear) return next
            gap = next
        }
        return gap
    }

    private inner class Patch(val face: Face, val at: Transform) {
        private val identity = at == Transform.IDENTITY
        val box = if (identity) face.extent else at.placed(face.extent)
        private val back = if (identity) Transform.IDENTITY else at.inverse()

        private fun toWorld(point: Vec3): Vec3 = if (identity) point else at.point(point)
        private fun toLocal(point: Vec3): Vec3 = if (identity) point else back.point(point)
        private fun toLocalDir(dir: Vec3): Vec3 = if (identity) dir else back.direction(dir)
        private fun toLocalBox(other: Aabb): Aabb = if (identity) other else back.placed(other)

        fun foot(point: Vec3): Vec3 {
            val p = toLocal(point)
            val surface = face.surface
            val q = surface.point(surface.parameters(p))
            if (face.locate(q, tolerance) != Containment.OUTSIDE) return toWorld(q)
            val index = checkNotNull(face.edgeTree.nearest(p) { face.edges[it].distanceTo(p) })
            val edge = face.edges[index]
            return toWorld(edge.curve.point(edge.parameterOf(p)))
        }

        fun furthest(axis: Vec3): Double? =
            face.spanAlong(toLocalDir(axis))?.let { if (identity) it.endInclusive else it.endInclusive + (at.translation dot axis) }

        fun starts(other: Patch, limit: Double): Sequence<Vec3> = sequence {
            val surface = other.face.surface
            if (surface is Sphere) yield(foot(other.toWorld(surface.frame.origin)))
            val axis = (surface as? Plane)?.let { toLocalDir(if (other.identity) it.frame.z else other.at.direction(it.frame.z)) }
            val toward = toLocalDir(other.box.center - box.center)
            val normal = axis ?: toward.takeIf { it.length > tolerance.linear }?.normalized()
            if (normal != null) {
                for (turn in face.turnsAlong(normal, tolerance.linear, tolerance)) yield(toWorld(turn))
            }
            yield(foot(box.center))
            val near = toLocalBox(other.box)
            for (patch in (face.surface as? BSplineSurface)?.spans.orEmpty()) {
                if (patch.hull().distanceTo(near) >= limit) continue
                val point = patch.point(patch.span.middleU, patch.span.middleV)
                if (face.locate(point, tolerance) != Containment.OUTSIDE) yield(toWorld(point))
            }
            for (index in face.edgeTree.whereWithin(near, limit)) {
                val edge = face.edges[index]
                if (normal != null) {
                    for (t in edge.extremes(normal)) yield(toWorld(edge.curve.point(t)))
                }
                yield(toWorld(edge.startVertex.position))
                yield(toWorld(edge.endVertex.position))
                yield(toWorld(edge.midpoint))
            }
        }
    }
}
