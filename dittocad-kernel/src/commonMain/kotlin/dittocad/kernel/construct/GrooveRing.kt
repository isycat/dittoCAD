package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

internal class GrooveRing(
    private val body: Body,
    private val wall: Double,
    private val asked: Tolerance,
    private val neighbours: (Face) -> Set<Face> = body::facesBeside,
) {
    fun hollow(open: Set<FaceName>, name: String): Body? {
        val slot = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() } ?: return null
        val shaft = slot.surface as? Cylinder ?: return null
        return slot.takeIf { it.forward && it.loops.size == 1 }?.let {
            outcomeOf { closedRing(slot, shaft, name, asked.over(body)) }.orNull()
        }
    }

    private fun closedRing(slot: Face, shaft: Cylinder, name: String, fit: Tolerance): Body? {
        val ends = neighbours(slot).filter { it.forward && it.surface is Cone }.takeIf { it.size == 2 } ?: return null
        val parts = RingProfile(shaft, wall, fit)
        val limits = ends.map { parts.end(it) ?: return null }.sortedBy { it.level }
        val sides = neighbours(ends.first()).intersect(neighbours(ends.last()))
        val complete = limits.all { it.face.edges.size == sides.size + 1 }
        val envelope = GrooveEnvelope(parts, neighbours).section(sides, limits)?.takeIf { complete } ?: return null
        return RingBore(body, parts).cavity(limits, envelope, name)?.let { hollowed(it, slot, fit) }
    }

    private fun hollowed(cut: Body, slot: Face, fit: Tolerance): Body? {
        if (cut.isEmpty || BodyCheck.findings(cut, fit).isNotEmpty()) return null
        val shells = body.shelledHeld.value
        val isolated = shells.count == 1 || body.facesMeeting(cut.bounds, fit.linear).all { shells.shellOf(it) == shells.shellOf(slot) }
        if (!isolated) return null
        val inside = cut.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name, it.origins) }
        return carriedBody(body, emptyMap(), inside).takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }
}

private class RingEnd(val face: Face, val rim: Edge, val level: Double, val limit: Double, val slope: Double)

private class RingProfile(val shaft: Cylinder, val wall: Double, val fit: Tolerance) {
    val frame = shaft.frame
    val radius = shaft.radius - wall

    fun parallel(other: Frame): Boolean = (other.z cross frame.z).length <= fit.angular

    fun aligned(other: Frame): Boolean = parallel(other) && frame.offAxis(other.origin) <= fit.linear

    fun end(face: Face): RingEnd? {
        val rim = face.edges.singleOrNull { it.isClosed } ?: return null
        val circle = rim.curve as? Circle ?: return null
        val cone = face.surface as Cone
        val level = frame.toLocal(circle.frame.origin).z
        val slope = abs(cone.slope)
        val offset = circle.radius + wall * (slope - sqrt(1 + slope * slope))
        return RingEnd(face, rim, level, offset, slope).takeIf {
            aligned(cone.frame) && aligned(circle.frame) && slope > fit.angular && circle.radius < shaft.radius
        }
    }
}

private class GrooveEnvelope(private val ring: RingProfile, private val neighbours: (Face) -> Set<Face>) {
    private val fit = ring.fit
    private val shaft = ring.shaft

    private class Groove(val face: Face, val center: Vec2, val radius: Double)

    private fun groove(face: Face): Groove? {
        val side = face.surface as? Cylinder ?: return null
        val p = ring.frame.toLocal(side.frame.origin)
        val center = Vec2(p.x, p.y)
        return Groove(face, center, side.radius + ring.wall).takeIf {
            ring.parallel(side.frame) && abs(center.length - shaft.radius) <= fit.linear
        }
    }

    fun section(sides: Set<Face>, limits: List<RingEnd>): ProfileLoop.Path? {
        val (lands, flutes) = sides.partition { it.forward }
        if (flutes.isEmpty() || lands.size != flutes.size || !sides.all { bounded(it, limits) }) return null
        val sorted = flutes.mapNotNull(::groove).sortedBy { atan2(it.center.y, it.center.x) }
        if (sorted.size != flutes.size) return null
        val radius = sorted.first().radius
        val clean = sorted.all { abs(it.radius - radius) <= fit.linear }
        val root = shaft.radius - radius
        return sorted.takeIf { clean && limits.all { end -> end.limit < root - fit.linear } }?.let(::outline)
    }

    private fun outline(sorted: List<Groove>): ProfileLoop.Path? {
        val corners = sorted.mapIndexed { i, first -> join(first, sorted[(i + 1) % sorted.size]) ?: return null }
        val arcs = sorted.mapIndexed { i, side -> Segment.ArcTo(corners[i], side.center, false) }
        return ProfileLoop.Path(corners.last(), arcs)
    }

    private fun bounded(face: Face, limits: List<RingEnd>): Boolean {
        val other = neighbours(face) - limits.map { it.face }.toSet()
        val rails = face.edges.filter { it.curve is Line }
        val along = rails.size == 2 && rails.all { ((it.curve as Line).direction cross ring.frame.z).length <= fit.angular }
        val paired = other.size == 2 && other.all { it.forward != face.forward }
        return face.loops.size == 1 && face.edges.size == rails.size + limits.size && along && paired
    }

    // Equal grooves exchange the nearest centre at their bisector. Both the moved and original land lie between its roots.
    private fun join(a: Groove, b: Groove): Vec2? {
        val land = neighbours(a.face).intersect(neighbours(b.face)).singleOrNull { it.surface is Cylinder } ?: return null
        val midpoint = (a.center + b.center) * 0.5
        val half = a.center.distanceTo(b.center) / 2
        if ((a.center cross b.center) <= 0.0 || half >= a.radius || midpoint.length <= fit.linear) return null
        val reach = sqrt(a.radius * a.radius - half * half)
        val near = midpoint.length - reach
        val far = midpoint.length + reach
        return (midpoint * (near / midpoint.length)).takeIf {
            near < ring.radius - fit.linear && far > shaft.radius + fit.linear &&
                land.surface.coincidesWith(shaft, fit, land.edges.first().midpoint)
        }
    }
}

private class RingBore(private val body: Body, private val ring: RingProfile) {
    private val fit = ring.fit
    private val frame = ring.frame
    private val wall = ring.wall

    private class Step(val face: Face, val edge: Edge)

    private fun next(from: Step): Step? {
        val face = body.facesOn(from.edge).singleOrNull { it !== from.face } ?: return null
        val exit = face.edges.singleOrNull { it !== from.edge } ?: return null
        val aligned = when (val surface = face.surface) {
            is Plane -> ring.parallel(surface.frame)
            is Cone -> ring.aligned(surface.frame)
            is Cylinder -> ring.aligned(surface.frame)
            else -> false
        }
        return Step(face, exit).takeIf { aligned && exit.isClosed && (exit.curve as? Circle)?.frame?.let(ring::aligned) == true }
    }

    private fun station(edge: Edge): Vec2 {
        val circle = edge.curve as Circle
        return Vec2(circle.radius, frame.toLocal(circle.frame.origin).z)
    }

    private fun hole(low: RingEnd, high: RingEnd): Double? {
        val chain = generateSequence(Step(low.face, low.rim), ::next).toList().takeIf { it.last().edge === high.rim } ?: return null
        val at = chain.map { station(it.edge) }
        val i = chain.indices.singleOrNull { index ->
            val face = chain[index].face
            !face.forward && face.surface is Cylinder && at[index - 1].y <= low.level + wall && at[index].y >= high.level - wall
        } ?: return null
        val fromLow = at.take(i)
        val fromHigh = at.drop(i).reversed()
        val radius = at[i].x + wall
        return radius.takeIf {
            radius < minOf(low.limit, high.limit) - fit.linear && closed(fromLow, low, 1.0) && closed(fromHigh, high, -1.0)
        }
    }

    private fun closed(end: List<Vec2>, limit: RingEnd, toward: Double): Boolean {
        if (end.size < 2) return false
        val reach = (end.last().y - limit.level) * toward
        return when {
            end.size == 2 -> abs(reach) <= fit.linear
            reach > fit.linear -> chamfer(end, limit, reach)
            else -> sleeve(end, limit, toward)
        }
    }

    private fun chamfer(end: List<Vec2>, limit: RingEnd, reach: Double): Boolean {
        val mouth = end[1]
        val slope = (mouth.x - end.last().x) / reach
        val atWall = mouth.x + wall * (sqrt(1 + slope * slope) - slope)
        val beveled = end.size == 3
        return beveled && abs(mouth.y - limit.level) <= fit.linear && slope > 0.0 && atWall <= end.last().x + wall
    }

    // A projecting sleeve narrower than the two walls together leaves only the step at its base.
    private fun sleeve(end: List<Vec2>, limit: RingEnd, toward: Double): Boolean {
        val step = end[end.lastIndex - 1]
        val behind = end.dropLast(1).all { p ->
            (p.y - limit.level) * toward <= fit.linear && p.x >= step.x - fit.linear && p.x <= end.first().x + fit.linear
        }
        val meets = end.first().x - step.x < 2 * wall - fit.linear && limit.limit < step.x + wall - fit.linear
        return abs(step.y - limit.level) <= fit.linear && abs(end.last().y - limit.level) <= fit.linear && behind && meets
    }

    private fun blank(low: RingEnd, high: RingEnd, name: String): Body? {
        val bore = hole(low, high) ?: return null
        val from = low.level + wall
        val to = high.level - wall
        val first = from + (ring.radius - low.limit) / low.slope
        val last = to - (ring.radius - high.limit) / high.slope
        if (first >= last - fit.linear) return null
        val shape = Profile.polygon(
            listOf(
                Vec2(bore, from),
                Vec2(low.limit, from),
                Vec2(ring.radius, first),
                Vec2(ring.radius, last),
                Vec2(high.limit, to),
                Vec2(bore, to),
            ),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(shape, Frame(frame.origin, frame.x, frame.z), axis, TWO_PI, name, fit).orFail()
    }

    fun cavity(limits: List<RingEnd>, path: ProfileLoop.Path, name: String): Body? {
        val (low, high) = limits
        val stock = blank(low, high, "$name.blank") ?: return null
        val base = frame.copy(origin = frame.origin + frame.z * low.level)
        val grooves = Solids.extrude(Profile(path), base, high.level - low.level, "$name.groove", fit).orFail()
        return Booleans.intersect(stock, grooves, fit).orFail()
    }
}
