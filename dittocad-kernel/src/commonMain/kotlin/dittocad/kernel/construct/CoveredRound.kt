package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal class CoveredRound(private val wall: Double, private val fit: Tolerance, private val neighbours: (Edge) -> List<Face>) {
    fun covers(face: Face): Boolean {
        val loop = face.loops.singleOrNull() ?: return false
        val rails = 2
        val ends = 2
        if (!face.forward || loop.coedges.size != rails + ends) return false
        return when (val surface = face.surface) {
            is Cylinder -> covered(face, surface.radius, surface.frame.z)
            is Torus -> surface.minor < wall && surface.major > surface.minor && covered(face, surface.minor, surface.frame.z)
            else -> false
        }
    }

    private fun covered(face: Face, radius: Double, axis: Vec3): Boolean {
        val uses = face.loops.single().coedges
        val (rails, ends) = uses.partition { rail(face, it.edge, axis) }
        if (rails.size != 2 || uses.indexOf(rails.last()) - uses.indexOf(rails.first()) != 2) return false
        val midpoints = rails.map { it.edge.midpoint }
        val span = midpoints.last() - midpoints.first()
        val between = inside(face, rails.first(), span) && inside(face, rails.last(), -span)
        if (!between) return false
        val surface = face.surface
        val coveredEnds = ends.all { coveredArc(face, it.edge, radius, axis) }
        return when {
            surface is Cylinder && radius >= wall -> coveredEnds && tip(face, rails, ends.first().edge)
            !rails.all { tangent(face, it.edge, axis) } -> false
            else -> coveredEnds || (surface is Torus && bore(surface, rails.map { it.edge }, ends.map { it.edge }))
        }
    }

    private fun tip(face: Face, rails: List<Coedge>, end: Edge): Boolean {
        val out = face.normalAt(end.midpoint)
        val (left, right) = rails
        return flank(face, left, right.edge.midpoint, out) && flank(face, right, left.edge.midpoint, out)
    }

    // Each half of the tip stays within one wall of its nearer rail, outside that flank's inner cylinder.
    private fun flank(tip: Face, side: Coedge, opposite: Vec3, out: Vec3): Boolean {
        val face = neighbours(side.edge).singleOrNull { it !== tip }?.takeIf { it.forward } ?: return false
        val flank = face.surface as? Cylinder ?: return false
        val axis = (tip.surface as Cylinder).frame.z
        val p = side.edge.midpoint
        val n = face.normalAt(p)
        val along = (side.edge.curve as Line).direction.normalized()
        val inward = tip.normalAt(p) cross (if (side.forward) along else -along)
        return flank.radius > wall + fit.linear && (flank.frame.z cross axis).length <= fit.angular &&
            abs(flank.signedDistance(p)) <= fit.linear && flank.signedDistance(opposite) < -fit.linear &&
            (n dot out) > fit.angular && (n dot inward) < -fit.angular
    }

    private fun bore(torus: Torus, rails: List<Edge>, ends: List<Edge>): Boolean {
        // Every meridian of the quarter round stays within one quarter-circle chord of the bore.
        if (sqrt(2.0) * torus.minor + fit.linear >= wall) return false
        val rim = rails.singleOrNull { abs((it.curve as Circle).radius - torus.major) <= fit.linear } ?: return false
        val bore = rails.singleOrNull { it !== rim } ?: return false
        val tube = bore.curve as Circle
        val end = (rim.curve as Circle).frame.origin - torus.frame.origin
        val quarter = abs(tube.radius - (torus.major - torus.minor)) <= fit.linear && abs(end.length - torus.minor) <= fit.linear &&
            abs((tube.frame.origin - torus.frame.origin) dot torus.frame.z) <= fit.linear
        val sector = BoreSector(torus, bore, end, fit)
        return quarter && sector.contains(rim) && ends.all { (it.curve as? BSplineCurve)?.let(sector::contains) == true }
    }

    private fun inside(face: Face, side: Coedge, span: Vec3): Boolean {
        val edge = side.edge
        val along = edge.curve.derivative((edge.start + edge.end) / 2.0)
        val inward = face.normalAt(edge.midpoint) cross (if (side.forward) along else -along)
        return (span dot inward) > fit.linear * inward.length
    }

    private fun rail(face: Face, edge: Edge, axis: Vec3): Boolean = when (val curve = edge.curve) {
        is Line -> face.surface is Cylinder && (curve.direction cross axis).length <= fit.angular
        is Circle -> face.surface is Torus && (curve.frame.z cross axis).length <= fit.angular &&
            ((curve.frame.origin - (face.surface as Torus).frame.origin) cross axis).length <= fit.linear
        else -> false
    }

    private fun coveredArc(face: Face, edge: Edge, radius: Double, axis: Vec3): Boolean {
        val circle = edge.curve as? Circle ?: return false
        val angle = abs(edge.end - edge.start)
        // The middle of the arc is farthest from the nearer of the two rails.
        val reach = 2.0 * radius * sin(angle / 4.0)
        val follows = when (val surface = face.surface) {
            is Cylinder -> (circle.frame.z cross axis).length <= fit.angular &&
                ((circle.frame.origin - surface.frame.origin) cross axis).length <= fit.linear
            is Torus -> meridian(surface, circle)
            else -> false
        }
        return follows && abs(circle.radius - radius) <= fit.linear && angle <= PI && reach + fit.linear < wall
    }

    private fun meridian(torus: Torus, circle: Circle): Boolean {
        val radial = circle.frame.origin - torus.frame.origin
        val normal = circle.frame.z
        val axis = torus.frame.z
        return abs(radial.length - torus.major) <= fit.linear && abs(radial dot axis) <= fit.linear &&
            abs(normal dot axis) <= fit.angular && abs(radial dot normal) <= fit.linear
    }

    private fun tangent(face: Face, edge: Edge, axis: Vec3): Boolean {
        val other = neighbours(edge).singleOrNull { it !== face } ?: return false
        val parallel = when (val surface = other.surface) {
            is Plane -> face.surface is Cylinder || (surface.frame.z cross axis).length <= fit.angular
            is Cylinder -> (surface.frame.z cross axis).length <= fit.angular && when (val round = face.surface) {
                is Cylinder -> true
                is Torus -> ((surface.frame.origin - round.frame.origin) cross axis).length <= fit.linear
                else -> false
            }
            else -> false
        }
        val p = edge.midpoint
        return parallel && abs(other.surface.signedDistance(p)) <= fit.linear &&
            (face.normalAt(p) - other.normalAt(p)).length <= fit.angular
    }
}

private class BoreSector(private val torus: Torus, bore: Edge, private val end: Vec3, private val fit: Tolerance) {
    private val axis = torus.frame.z
    private val arc = bore.curve as Circle
    private val sweep = abs(bore.end - bore.start)
    private val middle = (bore.midpoint - arc.frame.origin).normalized()
    private val half = (bore.start + bore.end) / 2.0
    private val limit = cos(sweep / 4.0)
    private val halves = listOf(bore.start, bore.end).map { (arc.point((it + half) / 2.0) - arc.frame.origin).normalized() }

    fun contains(rim: Edge): Boolean {
        val span = abs(rim.end - rim.start)
        val direction = (rim.midpoint - (rim.curve as Circle).frame.origin).normalized()
        val offset = atan2((direction cross middle).length, direction dot middle)
        return sweep <= 2 * PI && (offset + (span - sweep) / 2.0) * torus.major <= fit.linear
    }

    // Each half spans at most half a turn, so the control polygon bounds the spline in a convex sector.
    fun contains(spline: BSplineCurve): Boolean = halves.any { direction ->
        spline.points.all { point ->
            val delta = point - torus.frame.origin
            val radius = (delta cross axis).length
            radius <= torus.major + fit.linear && (delta dot end) >= -fit.linear * torus.minor &&
                (delta dot direction) >= limit * radius - fit.linear
        }
    }
}
