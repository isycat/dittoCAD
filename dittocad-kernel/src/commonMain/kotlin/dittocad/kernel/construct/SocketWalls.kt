package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.hypot

// A convex socket with a conical bottom inside a turned shaft.
internal class SocketWalls(
    private val body: Body,
    private val thickness: Double,
    private val fit: Tolerance,
    private val neighbours: (Face) -> Set<Face> = body::facesBeside,
) {
    fun hollow(open: Set<FaceName>, name: String): Body? {
        val slots = body.facesCalledAny(open)
        val seed = slots.firstOrNull()?.takeIf { it.surface is Plane } ?: return null
        val bottom = neighbours(seed).singleOrNull { !it.forward && it.surface is Cone } ?: return null
        return outcomeOf { hollow(bottom, slots, name) }.orNull()
    }

    private fun hollow(bottom: Face, slots: List<Face>, name: String): Body? {
        val walls = neighbours(bottom)
        if (!walls.containsAll(slots) || walls.any { it.surface !is Plane || it.loops.size != 1 }) return null
        val head = neighbours(slots.first()).singleOrNull { it !in walls && it !== bottom } ?: return null
        val turn = TurnedSocket(bottom.surface as Cone, thickness, fit)
        return profile(turn, head, walls + bottom)?.let { section ->
            turn.core(section, walls, slots, name)?.let { cavity ->
                val isolated = body.facesMeeting(cavity.bounds, fit.linear).all { it in section.shell }
                if (isolated) turn.open(body, cavity, section, slots) else null
            }
        }
    }

    private fun profile(turn: TurnedSocket, head: Face, socket: Set<Face>): SocketSection? {
        val shoulder = neighbours(head).singleOrNull { it !in socket }
        val shaft = shoulder?.let { neighbours(it).singleOrNull { f -> f !== head } }
        val tip = shaft?.let { neighbours(it).singleOrNull { f -> f !== shoulder } }
        if (shoulder == null || shaft == null || tip == null) return null
        val shell = socket + listOf(head, shoulder, shaft, tip)
        val closed = shell.all { shell.containsAll(neighbours(it)) }
        val round = listOf(shoulder, shaft, tip).all { face -> face.forward && face.edges.all { it.isClosed } }
        return if (closed && round) turn.profile(head, shoulder, shaft, tip)?.let { SocketSection(it, shell) } else null
    }
}

private class SocketSection(val profile: SocketProfile, val shell: Set<Face>)

private class SocketProfile(val outside: List<Vec2>, val inside: List<Vec2>, val start: Double, val shoulder: Double, val limit: Double)

private class TurnedSocket(private val seat: Cone, private val t: Double, private val fit: Tolerance) {
    private val axis = if (seat.slope > 0) seat.frame.z else -seat.frame.z
    private val origin = seat.frame.origin

    private fun height(p: Vec3) = (p - origin) dot axis

    private fun aligned(f: Frame) = (f.z cross axis).length <= fit.angular && f.offAxis(origin) <= fit.linear

    // A normal offset d changes the radius at fixed height by d times the slant per unit height.
    private fun at(cone: Cone, radius: Double, offset: Double) =
        height(cone.frame.origin) + (radius - cone.radius - offset * hypot(1.0, cone.slope)) / (cone.slope * (cone.frame.z dot axis))

    fun profile(head: Face, shoulder: Face, shaft: Face, nose: Face): SocketProfile? {
        val rim = shoulder.surface as? Cone
        val bar = shaft.surface as? Cylinder
        val tip = nose.surface as? Cone
        val plane = head.surface as? Plane ?: return null
        if (rim == null || bar == null || tip == null) return null
        val coaxial = aligned(rim.frame) && aligned(bar.frame) && aligned(tip.frame)
        val axial = (head.normalAt(origin) dot axis) > 0 && (head.normalAt(origin) cross axis).length <= fit.angular
        val slopes = rim.slope * (rim.frame.z dot axis) < 0 && tip.slope * (tip.frame.z dot axis) > 0
        val turned = coaxial && axial && slopes
        return if (turned && convexSocket(head)) section(height(plane.frame.origin), bar.radius - t, tip, rim) else null
    }

    private fun convexSocket(head: Face): Boolean {
        val loop = head.loops.singleOrNull { ring -> ring.coedges.all { it.edge.curve is Line } } ?: return false
        val sides = loop.coedges.map { it.endVertex.position - it.startVertex.position }
        return head.loops.size == 2 && (sides + sides.first()).zipWithNext().all { (a, b) -> ((a cross b) dot axis) < 0 }
    }

    private fun section(limit: Double, r: Double, tip: Cone, rim: Cone): SocketProfile? {
        val high = at(rim, r, -t)
        val low = at(tip, r, -t)
        val start = at(tip, 0.0, -t)
        val end = r + (limit - t - high) * (rim.slope * (rim.frame.z dot axis))
        val seatStart = at(seat, 0.0, t)
        val inside = listOf(Vec2(0.0, seatStart), Vec2((limit - seatStart) * abs(seat.slope), limit), Vec2(0.0, limit))
        val outside = listOf(Vec2(0.0, start), Vec2(r, low), Vec2(r, high), Vec2(end, limit - t), Vec2(0.0, limit - t))
        val seatEnd = at(seat, r, t)
        // The gap between tapers is linear in radius, so its minimum is at the axis or the rim.
        val separated = start < seatStart && low < seatEnd
        val ordered = start < low && separated && seatEnd < high && high < limit - t
        return if (ordered && end > fit.linear && r > end) SocketProfile(outside, inside, start, high, limit) else null
    }

    private fun radial(face: Face) = -face.normalAt(origin)

    private fun width(face: Face) = ((face.surface as Plane).frame.origin - origin) dot radial(face)

    fun core(section: SocketSection, walls: Set<Face>, slots: List<Face>, name: String): Body? {
        val shape = section.profile
        val across = Frame.fromZ(origin, axis, radial(slots.first()))
        val frame = Frame(origin, across.y, axis)
        val slab = strip(shape, walls, slots.toSet(), across, name) ?: return null
        fun turned(profile: List<Vec2>, role: String) = Solids.revolve(
            Profile.polygon(profile),
            frame,
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "$name.$role",
            fit,
        ).orFail()

        val sleeve = turned(shape.outside, "shaft")
        val cone = turned(shape.inside, "seat")
        // One clipped cone keeps all passages connected to the same cavity.
        val plug = Booleans.intersect(cone, slab, fit).orFail()
        return Booleans.subtract(sleeve, plug, fit).orFail().takeIf { it.shells.size == 1 && BodyCheck.findings(it, fit).isEmpty() }
    }

    fun open(body: Body, core: Body, section: SocketSection, slots: List<Face>): Body? {
        val made = Booleans.subtract(body, core, fit).orFail()
        return made.takeIf { slots.all { opened(section.profile, made, it) } && BodyCheck.soundSince(it, listOf(body), fit) }
    }

    private fun strip(section: SocketProfile, walls: Set<Face>, slots: Set<Face>, frame: Frame, name: String): Body? {
        val polar = walls.map { face ->
            val n = radial(face)
            val h = width(face) + if (face in slots) 0.0 else t
            if (abs(n dot axis) > fit.angular || width(face) <= fit.linear) return null
            Vec2((n dot frame.x) / h, (n dot frame.y) / h)
        }
        val outline = socketPolygon(polar) ?: return null
        val base = section.start
        val start = frame.copy(origin = origin + axis * base)
        return Prisms.of(start, Profile.polygon(outline), section.limit - base, "$name.open", fit).orFail()
    }

    private fun opened(section: SocketProfile, made: Body, face: Face): Boolean {
        val atSeat = at(seat, width(face), 0.0)
        val end = section.shoulder
        val point = origin + radial(face) * width(face) + axis * ((atSeat + end) / 2)
        return atSeat < end && face.locate(point, fit) == Containment.INSIDE && made.locate(point, fit) == Containment.OUTSIDE
    }
}

// A shifted plane bounds the socket exactly when its normal divided by its distance lies on the polar hull.
private fun socketPolygon(polar: List<Vec2>): List<Vec2>? {
    val ordered = polar.distinct().sortedWith(compareBy<Vec2> { it.x }.thenBy { it.y })
    fun chain(points: List<Vec2>): List<Vec2> {
        val kept = mutableListOf<Vec2>()
        for (p in points) {
            while (kept.size >= 2 && Predicates.orient2d(kept[kept.lastIndex - 1], kept.last(), p) <= 0) {
                kept.removeAt(kept.lastIndex)
            }
            kept.add(p)
        }
        return kept.dropLast(1)
    }
    val supports = chain(ordered) + chain(ordered.asReversed())
    if (supports.size <= 2) return null
    return (supports + supports.first()).zipWithNext { a, b ->
        val det = a cross b
        if (det <= 0) return null
        Vec2((b.y - a.y) / det, (a.x - b.x) / det)
    }
}
