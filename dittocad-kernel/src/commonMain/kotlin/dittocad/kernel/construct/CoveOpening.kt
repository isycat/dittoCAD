package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal class CoveOpening(private val width: Double, private val fit: Tolerance, private val neighbours: (Edge) -> List<Face>) {
    fun opened(slot: Face, closed: Body, name: String): Body? {
        if (closed.faceNamed(slot.name) !== slot) return null
        return section(slot)?.open(closed, name, slot.name)
    }

    fun section(slot: Face): Section? {
        val torus = slot.surface as? Torus ?: return null
        if (slot.forward || slot.loops.size != 1 || torus.minor > width + fit.linear) return null
        val (rails, ends) = slot.edges.partition { edge ->
            val ring = edge.curve as? Circle
            ring != null && (ring.frame.z cross torus.frame.z).length <= fit.angular
        }
        fun other(edge: Edge) = neighbours(edge).singleOrNull { it !== slot }
        val sides = rails.mapNotNull { edge -> other(edge)?.let { edge to it } }.toMap()
        val cap = rails.singleOrNull { sides[it]?.surface is Plane } ?: return null
        val flanks = rails - cap
        val stops = ends.mapNotNull(::other)
        val bounded = stops.size == 2 && stops.size == ends.size && sides.size == rails.size
        return if (bounded && aligned(slot, torus, cap, flanks, sides)) {
            Section(torus, cap, flanks.first(), sides.getValue(cap).name, stops)
        } else {
            null
        }
    }

    private fun aligned(slot: Face, torus: Torus, cap: Edge, flanks: List<Edge>, sides: Map<Edge, Face>): Boolean {
        val rim = cap.curve as Circle
        val axis = torus.frame.z
        val height = (rim.frame.origin - torus.frame.origin) dot axis
        val tube = flanks.firstOrNull()?.curve as? Circle ?: return false
        val square = abs(abs(height) - torus.minor) <= fit.linear && abs(rim.radius - torus.major) <= fit.linear
        return square && tube.radius > torus.major && sides.all { (edge, face) ->
            val ring = edge.curve as Circle
            val onTube = abs(tube.radius - ring.radius) <= fit.linear && tube.frame.origin.distanceTo(ring.frame.origin) <= fit.linear
            val joined = edge === cap || (face.surface is Cone && onTube)
            val coaxial = (ring.frame.z cross axis).length <= fit.angular &&
                ((ring.frame.origin - torus.frame.origin) cross axis).length <= fit.linear
            joined && coaxial && slot.normalAt(edge.midpoint).distanceTo(face.normalAt(edge.midpoint)) <= fit.angular
        }
    }

    inner class Section(private val torus: Torus, cap: Edge, flank: Edge, private val ceiling: FaceName, private val stops: List<Face>) {
        private val center = torus.frame.origin
        private val rim = cap.curve as Circle
        private val tube = flank.curve as Circle
        private val z = (rim.frame.origin - center).normalized()
        private val x = (cap.midpoint - rim.frame.origin).normalized()
        private val y = z cross x
        private val sweep = cap.end - cap.start
        private val base = torus.major
        private val corner = Vec2(base, 0.0)
        private val depth = torus.minor + width
        private val along = Vec2(tube.radius - base, (tube.frame.origin - center) dot z) * (1.0 / torus.minor)

        // The two inner tangent lines meet on the bisector of the rail normals.
        private val meet = Vec2(base + depth * along.x / (1.0 + along.y), depth)

        fun tool(name: String): Body? {
            val end = stops.mapNotNull(::limit).sorted()
            if (end.size != 2 || sweep > PI || end.last() - end.first() > PI) return null
            val straddles = end.first() < 0.0 && end.last() > 0.0
            if (!straddles || along.y < 0.0 || along.y >= 1.0) return null
            val start = end.first()
            val radial = x * cos(start) + y * sin(start)
            val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
            return Solids.revolve(profile(), Frame(center, radial, z), axis, end.last() - start, "$name.opening", fit).orFail()
        }

        fun open(closed: Body, name: String, pick: FaceName): Body? {
            val inner = closed.faceNamed(FaceName("$name.${ceiling.value}")) ?: return null
            val crest = center + x * meet.x + z * meet.y
            if (inner.edges.none { it.curve is Circle && it.distanceTo(crest) <= fit.linear }) return null
            val tool = tool(name) ?: return null
            val opened = Booleans.subtract(closed, tool, fit).orFail()
            return checked(opened, closed, crest, pick)
        }

        private fun checked(opened: Body, closed: Body, crest: Vec3, pick: FaceName): Body {
            val direction = along + Vec2(0.0, 1.0)
            val middle = direction * (1.0 / direction.length)
            val lip = center + x * (base + torus.minor * middle.x) + z * (torus.minor * middle.y)
            val through = listOf(lip, crest).all { opened.locate(it, fit) == Containment.OUTSIDE }
            if (!through || !BodyCheck.soundSince(opened, listOf(closed), fit)) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "the round on $pick does not reach the hollow",
                    at = listOf(lip, crest),
                    faces = listOf(pick),
                )
            }
            return opened
        }

        private fun profile(): Profile {
            val top = Vec2(base, depth)
            val start = corner + along * torus.minor
            val path = listOf(
                Segment.LineTo(corner + along * depth),
                Segment.LineTo(meet),
                Segment.LineTo(top),
                Segment.LineTo(Vec2(base, torus.minor)),
                Segment.ArcTo(start, corner, false),
            )
            return Profile(ProfileLoop.Path(start, path))
        }

        private fun limit(end: Face): Double? = when (val stop = end.surface) {
            is Plane -> radialEnd(stop, end.normalAt(stop.frame.origin))
            is Cone -> if (end.forward) coneEnd(stop) else null
            else -> null
        }

        private fun radialEnd(stop: Plane, normal: Vec3): Double? {
            if (abs(stop.signedDistance(center)) > fit.linear || abs(normal dot z) > fit.angular || width >= base) return null
            val span = sweep / 2.0 - asin(width / base)
            val direction = if ((normal dot y) > 0) 1.0 else -1.0
            val expected = y * (direction * cos(sweep / 2.0)) - x * sin(sweep / 2.0)
            return (direction * span).takeIf { expected.distanceTo(normal) <= fit.angular && span > fit.angular }
        }

        private fun coneEnd(stop: Cone): Double? {
            if ((stop.frame.z cross z).length > fit.angular) return null
            val delta = stop.frame.origin - center
            val r = (delta cross z).length
            val at = stop.radius - (delta dot stop.frame.z) * stop.slope
            // The whole end of the sweep must fit in the narrowest section of the hollow boss.
            val radius = at - width * hypot(1.0, stop.slope) + minOf(0.0, (stop.frame.z dot z) * stop.slope * depth)
            val extent = maxOf(abs(base - r), abs(base + depth - r))
            val phase = atan2(delta dot y, delta dot x)
            return phase.takeIf { extent + fit.linear < radius && abs(it) > sweep / 2.0 }
        }
    }
}
