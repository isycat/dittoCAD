package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.spanAlong
import kotlin.math.abs
import kotlin.math.hypot

internal class BallEnd(
    private val body: Body,
    private val t: Double,
    private val fit: Tolerance,
    private val neighbours: (Face) -> Set<Face> = body::facesBeside,
) {
    fun active(selected: Set<FaceName>): Set<FaceName> {
        val rim = selected.singleOrNull()?.let { body.facesCalled(it).singleOrNull() } ?: return selected
        if (rim.forward || rim.surface !is Cone) return selected
        val flat = neighbours(rim).singleOrNull { it.surface is Plane }
        val ball = flat?.let { neighbours(it).singleOrNull { side -> side.forward && side.surface is Sphere } }
        val contact = ball?.let(::end)
        return if (contact != null && rim in contact.mouths) emptySet() else selected
    }

    fun wall(face: Face): Pair<List<Face>, Body>? {
        if (!face.forward) return null
        val ball = when (face.surface) {
            is Sphere -> face
            is Cone -> neighbours(face).singleOrNull { it.forward && it.surface is Sphere }
            else -> null
        } ?: return null
        val end = end(ball) ?: return null
        return if (face in end.walls) end.walls to end.tool else null
    }

    private class End(val tool: Body, val walls: List<Face>, val mouths: Set<Face>)

    private fun end(ball: Face): End? {
        val around = neighbours(ball)
        val sides = around.filter { it.forward && it.surface is Cone }
        val flats = around.filter { it.surface is Plane }
        if (flats.size != 2 || sides.size != 2 || around.size != flats.size + sides.size) return null
        val outer = ball.surface as Sphere
        val (mouths, inner) = socket(flats, outer) ?: return null
        val local = sides.flatMapTo(linkedSetOf(), neighbours) + around + mouths + inner + ball
        return cut(sides, outer)?.isolated(body, local)?.let { End(it, sides + ball, mouths) }
    }

    fun socket(flats: List<Face>, outer: Sphere): Pair<Set<Face>, Face>? {
        val mouths = flats.mapNotNull { flat -> neighbours(flat).singleOrNull { !it.forward && it.surface is Cone } }.toSet()
        if (mouths.size != flats.size) return null
        val seats = mouths.mapNotNull { seat(it, outer) }
        val inner = seats.distinct().singleOrNull()
        return if (inner != null && seats.size == mouths.size && inner.edges.size == mouths.size) mouths to inner else null
    }

    private fun seat(rim: Face, outer: Sphere): Face? {
        val inner = neighbours(rim).singleOrNull { !it.forward && it.surface is Sphere } ?: return null
        val sphere = inner.surface as Sphere
        val concentric = sphere.frame.origin.distanceTo(outer.frame.origin) <= fit.linear
        val meeting = abs(outer.radius - sphere.radius - 2 * t) <= fit.linear
        return inner.takeIf { concentric && meeting && covered(rim) }
    }

    // Every point of the taper is within one generator of its retained circular edge.
    private fun covered(rim: Face): Boolean {
        val cone = rim.surface as? Cone ?: return false
        if (rim.edges.size != 2 || rim.edges.any { !it.isClosed }) return false
        val (a, b) = rim.edges.map { it.curve as? Circle ?: return false }
        val length = hypot(a.frame.origin.distanceTo(b.frame.origin), a.radius - b.radius)
        return coaxial(a, cone) && coaxial(b, cone) && length + fit.linear < t
    }

    private fun coaxial(circle: Circle, cone: Cone): Boolean {
        val aligned = (circle.frame.z cross cone.frame.z).length <= fit.angular
        return aligned && cone.frame.offAxis(circle.frame.origin) <= fit.linear
    }

    private fun cut(sides: List<Face>, outer: Sphere): BallCut? {
        val cone = sides.first().surface as Cone
        val stem = neighbours(sides.first()).singleOrNull { it.forward && it.surface is Cylinder } ?: return null
        val barrel = stem.surface as Cylinder
        val base = sides.map { base(it, stem, cone) ?: return null }
        val rim = base.first()
        val same = base.all { it.frame.origin.distanceTo(rim.frame.origin) <= fit.linear && abs(it.radius - barrel.radius) <= fit.linear }
        return if (same) BallCut(outer, cone, rim, t, fit) else null
    }

    private fun base(face: Face, stem: Face, cone: Cone): Circle? {
        val edge = face.edges.singleOrNull { stem in body.facesOn(it) } ?: return null
        val circle = edge.curve as? Circle ?: return null
        return circle.takeIf { coaxial(it, cone) && cone.coincidesWith(face.surface, fit, edge.midpoint) }
    }
}

internal class BallCut(
    private val ball: Sphere,
    private val cone: Cone,
    private val base: Circle,
    private val t: Double,
    private val fit: Tolerance,
) {
    private val axis = if (cone.slope > 0) cone.frame.z else -cone.frame.z
    private val centre = ball.frame.origin
    private val bottom = (base.frame.origin - centre) dot axis

    fun isolated(body: Body, local: Set<Face>): Body? {
        val tool = tool() ?: return null
        val near = body.facesMeeting(tool.bounds, fit.linear)
        return tool.takeIf { near.all { it in local || behind(it) } }
    }

    private fun behind(face: Face): Boolean {
        val span = face.spanAlong(axis) ?: return false
        return span.endInclusive <= (base.frame.origin dot axis) + fit.linear
    }

    fun tool(): Body? {
        val tangent = abs(cone.signedDistance(centre) + ball.radius) <= fit.linear
        val centred = cone.frame.offAxis(centre) <= fit.linear && cone.frame.offAxis(base.frame.origin) <= fit.linear
        if (!tangent || !centred || abs(cone.slope) <= fit.angular) return null
        val k = abs(cone.slope)
        val slant = hypot(1.0, k)
        val r = ball.radius - t
        val stop = -k * r / slant
        val u = base.radius - t
        val join = bottom + t * k / (slant + 1.0)
        if (u <= fit.linear || stop <= join + fit.linear || r / slant <= u + fit.linear) return null
        val back = ball.radius + t
        val section = listOf(
            Vec2(0.0, stop),
            Vec2(r / slant, stop),
            Vec2(u, join),
            Vec2(u, bottom),
            Vec2(back, bottom),
            Vec2(back, back),
            Vec2(0.0, back),
        )
        val frame = Frame(centre, cone.frame.x, axis)
        val turn = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(section), frame, turn, TWO_PI, "shell.cap", fit).orNull()
    }
}
