package dittocad.kernel.blend

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs

/** A face of the first of two fillets running on into each other, the face of the second it runs on into, and the edge between them. */
internal class FacePair(val from: Face, val into: Face, val seam: Edge)

/**
 * Two fillets of one size running on into each other as in [SmoothPass], where the ball comes to one of the two edges
 * between their faces before the other, as where those edges do not lie in one section across the fillets. The first
 * fillet ends on the ball's arc where its contact comes to the nearer of them, the second begins on the ball's arc where
 * its contact leaves the farther, and between the two the ball rolls on one face of each: a piece of fillet of its own,
 * between two faces that meet nowhere but at the vertex.
 */
internal class StaggeredPass(
    private val vertex: Vertex,
    private val a: Ending,
    private val b: Ending,
    private val pairs: List<FacePair>,
    private val cornerName: (List<Face>) -> FaceName,
    private val tolerance: Tolerance,
    fit: Tolerance = tolerance,
) {
    private val at = vertex.position
    private val near = maxOf(a.size * SMOOTH, fit.linear)
    private val meeting = tolerance.copy(linear = near)

    /** The ball touching a face at [on], its centre [centre]. */
    private class Ball(val on: Vec3, val centre: Vec3)

    /** The ball where [contact] crosses the edge between the faces of [pair], on the side of them [way] tells. */
    private fun ballAt(contact: Curve, pair: FacePair, way: Double): Ball? =
        tried { crossingNear(contact, pair.seam.curve, at, meeting) }?.let { Ball(it, it + pair.from.normalAt(it) * (a.size * way)) }

    /** Whether [ball] touches [face] too, from the side of it [way] tells: at a square corner it lies its size off the other side's as well. */
    private fun touches(face: Face, ball: Ball, way: Double): Boolean {
        val off = face.surface.signedDistance(ball.centre) * (if (face.forward) 1.0 else -1.0)
        return abs(off - a.size * way) <= near
    }

    private fun footOn(surface: Surface, ball: Ball) = ball.centre - surface.gradient(ball.centre) * surface.signedDistance(ball.centre)

    /** The joint, or null where the ball does not cross one of the edges before the other. */
    fun joint(): Joint? = pairs.indices.firstNotNullOfOrNull { sooner ->
        SIDES.firstNotNullOfOrNull { way -> joint(pairs[sooner], pairs[1 - sooner], way) }
    }

    /** The joint where the ball, on the side of the faces [way] tells, crosses the edge of [sooner] before that of [later]. */
    private fun joint(sooner: FacePair, later: FacePair, way: Double): Joint? {
        val first = ballAt(a.contactOn(sooner.from), sooner, way)?.takeIf { touches(later.from, it, way) }
        val last = ballAt(b.contactOn(later.into), later, way)?.takeIf { touches(sooner.into, it, way) }
        if (first == null || last == null) return null
        // Seen the way the first fillet's edge comes to the vertex, the second's end lies past the first's.
        val along = a.edge.curve.derivative(a.edge.parameterOf(at)).normalized() * (if (a.edge.endVertex === vertex) 1.0 else -1.0)
        if (((last.centre - first.centre) dot along) <= tolerance.linear) return null
        return rolledBetween(sooner, later, first, last, way)
    }

    private fun rolledBetween(sooner: FacePair, later: FacePair, first: Ball, last: Ball, way: Double): Joint {
        val (onto, off) = sooner.into to later.from
        val offsetOf = { face: Face -> face.surface.offset(face.surface.signedDistance(first.centre)) }
        val path = sectionNear(offsetOf(onto), offsetOf(off), first.centre, a.size, tolerance, listOf(first.centre, last.centre))
        val (firstOnto, lastOnto) = Vertex(first.on) to Vertex(footOn(onto.surface, last))
        val (firstOff, lastOff) = Vertex(footOn(off.surface, first)) to Vertex(last.on)
        val (alongOnto, alongOff) = footOf(path, onto.surface, tolerance) to footOf(path, off.surface, tolerance)
        val surface = tubeAbout(path, onto.surface, first.on, firstOff.position)
        val (firstArc, lastArc) = arcOf(first, firstOnto, firstOff) to arcOf(last, lastOnto, lastOff)
        val (cutOnto, cutOff) = along(alongOnto, firstOnto, lastOnto, at) to along(alongOff, firstOff, lastOff, at)
        val outward = way < 0.0
        val loop = closedLoop(listOf(firstArc, cutOnto, lastArc, cutOff), surface, outward)
        val loose = mapOf(
            firstOnto to maxOf(missed(alongOnto, firstOnto), missed(a.contactOn(sooner.from), firstOnto)),
            firstOff to maxOf(missed(alongOff, firstOff), missed(a.contactOn(off), firstOff)),
            lastOnto to maxOf(missed(alongOnto, lastOnto), missed(b.contactOn(onto), lastOnto)),
            lastOff to maxOf(missed(alongOff, lastOff), missed(b.contactOn(later.into), lastOff)),
        ).filterValues { it > tolerance.linear }
        return Joint(
            ends = mapOf(sooner.seam to firstOnto, later.seam to lastOff),
            contacts = mapOf(
                (a.edge to sooner.from) to firstOnto,
                (a.edge to off) to firstOff,
                (b.edge to onto) to lastOnto,
                (b.edge to later.into) to lastOff,
            ),
            links = mapOf(onto to listOf(cutOnto), off to listOf(cutOff)),
            blendEnds = mapOf(a.edge to listOf(firstArc), b.edge to listOf(lastArc)),
            corners = listOf(Face(surface, outward, listOf(loop), cornerName(listOf(onto, off)))),
            loose = loose,
            looseEdges = loose.values.maxOrNull()?.let { gap ->
                listOf(firstArc, lastArc, cutOnto, cutOff).associateWith { gap }
            }.orEmpty(),
        )
    }

    /** The arc of [ball] between the points it touches the two faces at, the short way round. */
    private fun arcOf(ball: Ball, from: Vertex, to: Vertex): Edge {
        val (toFrom, toTo) = from.position - ball.centre to to.position - ball.centre
        val circle = Circle(Frame.fromZ(ball.centre, toFrom cross toTo), a.size)
        return along(circle, from, to, ball.centre + (toFrom + toTo).normalized() * a.size)
    }

    /** The ball's surface about [path]: a cylinder, a torus or a pipe, seamed away from the arc between [from] and [to]. */
    private fun tubeAbout(path: Curve, reference: Surface, from: Vec3, to: Vec3): Surface {
        val seamed = { probe: Surface ->
            val (start, end) = probe.parameters(from).y to probe.parameters(to).y
            start + wrapped(end - start, -PI, TWO_PI) / 2 - PI
        }
        return when (path) {
            is Line -> Cylinder(Frame.fromZ(path.origin, path.direction), a.size)
            is Circle -> Torus(path.frame, path.radius, a.size).let { it.copy(seam = seamed(it)) }
            else -> Pipe(path, a.size, reference, -PI).let { it.copy(seam = seamed(it)) }
        }
    }

    private fun missed(curve: Curve, end: Vertex) = curve.point(curve.parameter(end.position)).distanceTo(end.position)

    private companion object {
        val SIDES = listOf(1.0, -1.0)
    }
}
