package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

internal class BoreEnds(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun follows(loop: Loop, side: Face?, plane: Plane, radius: Double): Boolean {
        val shaft = side?.takeIf { it.forward }?.surface as? Cylinder ?: return false
        val edge = loop.coedges.singleOrNull()?.edge ?: return false
        val aligned = (shaft.frame.z cross plane.frame.z).length <= fit.angular
        return aligned && abs(shaft.radius - radius) <= fit.linear && circle(edge, shaft.frame) != null
    }

    private class End(val height: Double, val normal: Double, val extended: Boolean = false)

    private fun circle(edge: Edge, frame: Frame): Circle? {
        val rim = edge.curve as? Circle ?: return null
        val aligned = (rim.frame.z cross frame.z).length <= fit.angular && frame.offAxis(rim.frame.origin) <= fit.linear
        return rim.takeIf { edge.isClosed && aligned && abs(edge.end - edge.start - rim.period) <= fit.angular }
    }

    private fun end(face: Face, shaft: Cylinder, edge: Edge, wall: Double): End? {
        val rim = circle(edge, shaft.frame)?.takeIf { abs(it.radius - shaft.radius) <= fit.linear } ?: return null
        val mate = incident(edge).singleOrNull { it !== face } ?: return null
        if (mate.name in open) return toLip(mate, shaft, edge, wall)
        val axis = shaft.frame.z
        val normal = mate.normalAtMiddleOf(edge)
        val flat = mate.surface is Plane && (normal cross axis).length <= fit.angular
        return End((rim.frame.origin - shaft.frame.origin) dot axis, if (flat) normal dot axis else 0.0)
    }

    private fun toLip(mate: Face, shaft: Cylinder, edge: Edge, wall: Double): End? {
        val cone = mate.surface as? Cone ?: return null
        if (mate.forward || mate.edges.size != 2 || open.size != 1) return null
        val neck = rim(edge, cone) ?: return null
        val lip = mate.edges.singleOrNull { it !== edge }?.let { rim(it, cone) } ?: return null
        val deck = incident(lip.edge).singleOrNull { it !== mate && it.name !in open && it.surface is Plane } ?: return null
        val axis = shaft.frame.z
        val normal = deck.normalAtMiddleOf(lip.edge)
        val width = lip.radius - neck.radius
        val depth = (lip.height - neck.height) * (normal dot cone.frame.z)
        val square = (axis cross normal).length <= fit.angular && (axis cross cone.frame.z).length <= fit.angular
        val covered = withinWall(width, wall) && withinWall(depth, wall)
        val centre = (lip.edge.curve as Circle).frame.origin
        return End((centre - shaft.frame.origin) dot axis, 0.0, true).takeIf { square && covered }
    }

    private fun withinWall(length: Double, wall: Double) = length > fit.linear && length <= wall + fit.linear

    private fun undercut(face: Face, shaft: Cylinder): Boolean = face.edges.any { rim ->
        val side = incident(rim).singleOrNull { it !== face && it.forward && it.name !in open } ?: return@any false
        val cone = side.surface as? Cone ?: return@any false
        val coaxial = (cone.frame.z cross shaft.frame.z).length <= fit.angular && shaft.frame.offAxis(cone.frame.origin) <= fit.linear
        val far = face.edges.single { it !== rim }
        val step = (far.midpoint - rim.midpoint) dot cone.frame.z
        coaxial && step * cone.slope < -fit.linear
    }

    fun bottom(face: Face, shaft: Cylinder, wall: Double): Body? {
        if (face.forward || face.edges.size != 2 || face.name in open) return null
        val ends = face.edges.mapNotNull { end(face, shaft, it, wall) }.sortedBy { it.height }
        if (ends.isEmpty()) return notch(face, shaft, wall)
        if (ends.size != 2 || ends.first().height + fit.linear >= ends.last().height) return null
        val (low, high) = ends
        val start = if (low.normal > 0.0) low.height - wall else low.height
        val stop = if (high.normal < 0.0) high.height + wall else high.height
        val shifted = start < low.height || stop > high.height
        val extended = low.extended || high.extended || shifted
        return if (extended || undercut(face, shaft)) annulus(shaft, start, stop, wall) else null
    }

    fun recessed(face: Face, shaft: Cylinder, span: ClosedFloatingPointRange<Double>, wall: Double): Body? {
        if (face.forward || face.name in open) return null
        if (face.loops.size == 1) return slot(face, shaft, wall)
        if (face.loops.size != 2) return null
        val circle = face.edges.singleOrNull { it.isClosed && it.curve is Circle }
        val floor = circle?.let { end(face, shaft, it, wall) }?.takeUnless { it.extended } ?: return null
        return when {
            floor.normal > 0.0 && floor.height in span.start..(span.start + wall) ->
                annulus(shaft, floor.height - wall, span.endInclusive, wall)
            floor.normal < 0.0 && floor.height in (span.endInclusive - wall)..span.endInclusive ->
                annulus(shaft, span.start, floor.height + wall, wall)
            else -> null
        }
    }

    private fun slot(face: Face, shaft: Cylinder, wall: Double): Body? {
        val (ends, sides) = face.edges.partition { it.curve is Circle }
        val straight = sides.all { edge ->
            val line = edge.curve as? Line
            line != null && (line.direction cross shaft.frame.z).length <= fit.angular
        }
        if (ends.size != 2 || sides.size != 2 || !straight) return null
        val arcs = ends.mapNotNull { floorArc(it, shaft) }
        return if (arcs.size == ends.size) betweenFloors(face, ends, arcs, wall) else null
    }

    private fun betweenFloors(face: Face, ends: List<Edge>, arcs: List<Circle>, wall: Double): Body? {
        val (low, high) = ends
        val (bottom, top) = arcs
        val rise = top.frame.origin - bottom.frame.origin
        if (rise.length <= fit.linear || (low.midpoint + rise).distanceTo(high.midpoint) > fit.linear) return null
        val up = rise.normalized()
        return if (onFloor(face, low, up) && onFloor(face, high, -up)) sector(low, bottom, up, rise.length + wall, wall) else null
    }

    private fun onFloor(face: Face, edge: Edge, up: Vec3): Boolean {
        val floor = incident(edge).singleOrNull { it !== face && it.surface is Plane } ?: return false
        val normal = floor.normalAtMiddleOf(edge)
        return (normal cross up).length <= fit.angular && (normal dot up) > 0.0
    }

    private fun floorArc(edge: Edge, shaft: Cylinder): Circle? {
        val arc = edge.curve as? Circle ?: return null
        val coaxial = shaft.frame.offAxis(arc.frame.origin) <= fit.linear && (arc.frame.z cross shaft.frame.z).length <= fit.angular
        return arc.takeIf { !edge.isClosed && coaxial && abs(arc.radius - shaft.radius) <= fit.linear }
    }

    private fun notch(face: Face, shaft: Cylinder, wall: Double): Body? {
        val rim = face.edges.singleOrNull { it.curve is Circle } ?: return null
        val arc = floorArc(rim, shaft) ?: return null
        val top = face.edges.single { it !== rim }
        val floor = incident(rim).singleOrNull { it !== face && it.name !in open && it.surface is Plane } ?: return null
        val outer = incident(top).singleOrNull { it !== face && it.forward && it.name !in open }?.surface as? Cylinder ?: return null
        val up = floor.normalAtMiddleOf(rim)
        val rises = ((top.midpoint - arc.frame.origin) dot up) > fit.linear
        return heightAboveFloor(arc, up, outer, wall)?.takeIf { rises }?.let { sector(rim, arc, up, it, wall) }
    }

    // The point of the arc nearest the outer axis in plan has the greatest height above the floor.
    private fun heightAboveFloor(arc: Circle, up: Vec3, outer: Cylinder, wall: Double): Double? {
        val axis = outer.frame.z
        if ((up cross arc.frame.z).length > fit.angular || abs(up dot axis) > fit.angular) return null
        val delta = arc.frame.origin - outer.frame.origin
        val level = delta dot up
        val nearest = abs(delta dot (up cross axis)) - arc.radius
        if (level <= fit.linear || nearest <= wall || nearest >= outer.radius) return null
        val rise = sqrt((outer.radius - nearest) * (outer.radius + nearest)) - level
        return rise.takeIf { it > fit.linear }
    }

    private fun sector(rim: Edge, arc: Circle, up: Vec3, height: Double, wall: Double): Body? {
        val centre = arc.frame.origin
        val axis = arc.frame.z
        val frame = Frame(centre, (arc.point(rim.start) - centre).normalized(), axis)
        val (low, high) = if ((axis dot up) > 0.0) -wall to height else -height to wall
        val inner = arc.radius
        val outer = inner + wall
        val section = Profile.polygon(listOf(Vec2(inner, low), Vec2(outer, low), Vec2(outer, high), Vec2(inner, high)))
        val turn = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(section, frame, turn, rim.end - rim.start, "shell.notch", fit).orNull()
    }

    // Only the annulus continues past the old floor. Its centre may contain another opening.
    private fun annulus(shaft: Cylinder, start: Double, stop: Double, wall: Double): Body? {
        val centre = Vec2(0.0, 0.0)
        val bore = ProfileLoop.Round(centre, shaft.radius, false)
        val profile = Profile(ProfileLoop.Round(centre, shaft.radius + wall), listOf(bore))
        val frame = shaft.frame.copy(origin = shaft.frame.origin + shaft.frame.z * start)
        return Solids.extrude(profile, frame, stop - start, "shell.hole", fit).orNull()
    }

    private class Rim(val edge: Edge, val radius: Double, val height: Double)

    private fun rim(edge: Edge, cone: Cone): Rim? {
        val arc = circle(edge, cone.frame) ?: return null
        val height = (arc.frame.origin - cone.frame.origin) dot cone.frame.z
        return Rim(edge, arc.radius, height).takeIf { abs(arc.radius - cone.radius - cone.slope * height) <= fit.linear }
    }

    private fun follows(face: Face, cone: Cone, rim: Rim): Boolean {
        val mate = incident(rim.edge).singleOrNull { it !== face && !it.forward && it.name !in open } ?: return false
        val tube = mate.surface as? Cylinder ?: return false
        val aligned = (tube.frame.z cross cone.frame.z).length <= fit.angular && tube.frame.offAxis(cone.frame.origin) <= fit.linear
        val far = mate.edges.singleOrNull { it !== rim.edge }?.let { circle(it, cone.frame) }
        val beyond = far?.let { (it.frame.origin - cone.frame.origin) dot cone.frame.z }
        val rises = beyond != null && (beyond - rim.height) * cone.slope > fit.linear
        return aligned && rises && abs(tube.radius - rim.radius) <= fit.linear
    }

    fun point(face: Face, cone: Cone, wall: Double): Profile? {
        if (face.name in open || abs(cone.slope) <= fit.angular) return null
        if (face.edges.size != (if (face.forward) 2 else 1)) return null
        val ends = face.edges.mapNotNull { rim(it, cone) }.sortedBy { it.radius }
        val wide = ends.lastOrNull()?.takeIf { ends.size == face.edges.size } ?: return null
        val side = onPoint(face, cone, wide) ?: return null
        return pointedEnd(cone, ends, wall, side)?.let { Profile.polygon(if (cone.slope > 0) it else it.asReversed()) }
    }

    private fun onPoint(face: Face, cone: Cone, wide: Rim): Face? {
        val side = incident(wide.edge).singleOrNull { it !== face && it.name !in open } ?: return null
        val tube = side.surface as? Cylinder ?: return null
        val aligned = (tube.frame.z cross cone.frame.z).length <= fit.angular && tube.frame.offAxis(cone.frame.origin) <= fit.linear
        return side.takeIf { aligned && side.forward == face.forward && abs(tube.radius - wide.radius) <= fit.linear }
    }

    private fun pointedEnd(cone: Cone, ends: List<Rim>, wall: Double, side: Face): List<Vec2>? {
        val rim = ends.last()
        val by = if (side.forward) -wall else wall
        val slope = cone.slope
        val slant = hypot(1.0, slope)
        val tip = rim.height - (rim.radius + by * slant) / slope
        val meet = rim.height - by * slope / (slant + 1.0)
        val radius = rim.radius + by
        val seam = Vec2(radius, meet)
        val axis = Vec2(0.0, tip)
        return when {
            radius <= fit.linear || abs(meet - rim.height) <= fit.linear -> null
            !side.forward -> listOf(axis, seam, Vec2(radius, rim.height), Vec2(0.0, rim.height))
            // The end plane survives if its offset still cuts a disk on the shifted cone.
            ends.first().radius * (slant + abs(slope)) >= wall - fit.linear -> null
            else -> cappedPoint(cone, ends, side, seam, axis)
        }
    }

    private fun cappedPoint(cone: Cone, ends: List<Rim>, side: Face, seam: Vec2, axis: Vec2): List<Vec2>? {
        val (start, rim) = ends
        val lid = incident(start.edge).singleOrNull { it.surface is Plane && it.name !in open } ?: return null
        val other = side.edges.singleOrNull { it !== rim.edge }?.let { circle(it, cone.frame) } ?: return null
        val end = (other.frame.origin - cone.frame.origin) dot cone.frame.z
        val cap = lid.edges.size == 1 && (lid.normalAtMiddleOf(start.edge) dot cone.frame.z) * cone.slope < 0
        val cutting = listOf(
            Vec2(0.0, start.height),
            Vec2(start.radius, start.height),
            Vec2(rim.radius, rim.height),
            Vec2(rim.radius, seam.y),
            seam,
            axis,
        )
        return cutting.takeIf { cap && (end - seam.y) * cone.slope > fit.linear }
    }

    fun taper(face: Face, cone: Cone, wall: Double, profile: List<Vec2>): List<Vec2>? {
        if (face.forward || face.name in open || face.edges.size != 2) return null
        val rims = face.edges.mapNotNull { rim(it, cone) }.sortedBy { it.radius }
        val ends = rims.size == 2 && profile.size == 2 * rims.size
        if (!ends || !follows(face, cone, rims.last())) return null
        val (small, large) = rims
        val join = tubeHeight(large.height, cone.slope, wall)
        // The shifted floor can carry the taper past its old narrow rim.
        val end = if (cone.slope > 0.0) profile.first().y + wall else profile.last().y - wall
        val shifted = abs(end - small.height) <= fit.linear
        val inside = (join - small.height) * cone.slope > fit.linear
        return if (inside || shifted) trim(profile, large.radius + wall, join, cone.slope) else null
    }

    fun shoulder(face: Face, cone: Cone, wall: Double, profile: List<Vec2>): List<Vec2>? {
        if (!face.forward || face.name in open || profile.any { it.x <= fit.linear }) return null
        val circle = face.loops.mapNotNull { it.coedges.singleOrNull()?.edge?.let { edge -> rim(edge, cone) } }.minByOrNull { it.radius }
        if (circle == null || !onShaft(face, circle, cone)) return null
        val radius = circle.radius - wall
        val join = circle.height + wall * cone.slope / (hypot(1.0, cone.slope) + 1.0)
        return beyond(circle.height, Vec2(radius, join), profile)
    }

    fun shoulders(walls: List<Face>, cone: Cone, wall: Double, profile: List<Vec2>): List<Vec2>? {
        val rimCount = 2
        if (walls.size < 2 || profile.size != 2 * rimCount || profile.any { it.x <= fit.linear }) return null
        val neck = if (cone.slope < 0.0) profile.last().y else profile.first().y
        if (!walls.all { onArc(it, cone, neck) }) return null
        val radius = cone.radius + cone.slope * neck - wall
        val join = neck + wall * cone.slope / (hypot(1.0, cone.slope) + 1.0)
        return beyond(neck, Vec2(radius, join), profile)
    }

    private fun onArc(face: Face, cone: Cone, neck: Double): Boolean {
        if (!face.forward || face.name in open || face.loops.size != 1) return false
        val edge = face.edges.singleOrNull { edge ->
            val arc = edge.curve as? Circle ?: return@singleOrNull false
            val offset = arc.frame.origin - cone.frame.origin
            val aligned = (arc.frame.z cross cone.frame.z).length <= fit.angular
            val onAxis = (offset cross cone.frame.z).length <= fit.linear
            val same = abs((offset dot cone.frame.z) - neck) <= fit.linear
            val matched = aligned && onAxis && same
            matched && !edge.isClosed
        } ?: return false
        val radius = cone.radius + cone.slope * neck
        val same = abs((edge.curve as Circle).radius - radius) <= fit.linear && cone.coincidesWith(face.surface, fit, edge.midpoint)
        val rim = Rim(edge, radius, neck)
        return same && onShaft(face, rim, cone)
    }

    private fun onShaft(face: Face, rim: Rim, cone: Cone): Boolean {
        val mate = incident(rim.edge).singleOrNull { it !== face && it.forward && it.name !in open } ?: return false
        val tube = mate.surface as? Cylinder ?: return false
        val aligned = (tube.frame.z cross cone.frame.z).length <= fit.angular && tube.frame.offAxis(cone.frame.origin) <= fit.linear
        return aligned && abs(tube.radius - rim.radius) <= fit.linear
    }

    // The shaft continues under the flare to the new crossing. The cone alone would close the bore.
    private fun beyond(height: Double, join: Vec2, profile: List<Vec2>): List<Vec2>? {
        val (a, b, c, d) = profile
        if (join.x <= fit.linear || join.y <= a.y + fit.linear || join.y >= d.y - fit.linear) return null
        return when {
            abs(height - a.y) <= fit.linear && join.y > height -> listOf(Vec2(join.x, a.y), b, c, d, join)
            abs(height - d.y) <= fit.linear && join.y < height -> listOf(a, b, c, Vec2(join.x, d.y), join)
            else -> null
        }
    }

    fun atTube(profile: List<Vec2>, cone: Cone, wall: Double, radius: Double, height: Double): List<Vec2>? {
        val join = tubeHeight(height, cone.slope, wall)
        return trim(profile, radius + wall, join, cone.slope)
    }

    private fun tubeHeight(height: Double, slope: Double, wall: Double): Double = height - wall * slope / (hypot(1.0, slope) + 1.0)

    private fun trim(profile: List<Vec2>, radius: Double, join: Double, slope: Double): List<Vec2>? {
        val quadrilateral = 4
        if (profile.size != quadrilateral) return null
        val (a, b, c, d) = profile
        val corner = Vec2(radius, join)
        if (join <= a.y + fit.linear || join >= d.y - fit.linear) return null
        return if (slope > 0.0) {
            if (radius > d.x + fit.linear) listOf(a, b, corner, Vec2(radius, c.y), d) else null
        } else {
            if (radius > a.x + fit.linear) listOf(a, Vec2(radius, b.y), corner, c, d) else null
        }
    }
}
