package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.numbers.Message
import kotlin.math.PI
import kotlin.math.abs

/**
 * Three blends of one size at a corner of three planar faces, two of one kind sharing face `s` and the third, the odd
 * one, of the other kind between their other faces. The result is the odd edge blended first and the pair then
 * following the outline that leaves on `s`. Fillets: the odd fillet runs on to the plane of the pair's ball centres,
 * and there their balls, rolling on `s`, come round its cylinder twice the radius out from its axis, sweeping a torus
 * where the odd edge is square to `s` and a pipe round an ellipse where it is not. Chamfers, where the odd edge is
 * square to `s`: the outline has a straight piece where the odd chamfer meets `s`, and the pair's chamfers mitre into
 * a flat facet along it, the chamfer between `s` and the odd one.
 */
internal class MixedCorner(
    private val vertex: Vertex,
    blended: List<Sweep>,
    private val faces: List<Face>,
    private val cornerName: (List<Face>) -> FaceName,
    private val tolerance: Tolerance,
) {
    private val odd = blended.single { sweep -> blended.count { it.convex == sweep.convex } == 1 }
    private val pair = blended.filter { it !== odd }
    private val s = faces.single { face -> pair.all { it.forward === face || it.backward === face } }
    private val normal = outwardNormal(s)
    private val pairConvex = pair.first().convex

    /** From the pair's section towards `s`: out of the material for convex blends, into it for concave ones. */
    private val towardS = normal * (if (pairConvex) 1.0 else -1.0)

    fun joint(): Joint {
        val sections = (pair + odd).map(Sweep::section).distinct()
        if (sections.size > 1 || (sections.single() as? Section.Round)?.varies == true) {
            notBuilt("blends of both kinds and different sizes meeting at a corner of three faces")
        }
        return when (val section = sections.single()) {
            is Section.Round -> rounded(section.radius)
            is Section.Flat -> {
                if ((odd.direction cross normal).length > tolerance.angular) {
                    notBuilt("three chamfers of both kinds at a corner whose odd edge is not square to the face the other two share")
                }
                if (!section.even) notBuilt("chamfers of two distances of both kinds at a corner of three faces")
                chamfered(section.distance)
            }
        }
    }

    /**
     * Each of the pair's balls comes round the odd fillet where its path passes nearest the odd axis, twice the radius
     * from it: both paths lie in the plane of the pair's centres, parallel to `s`, and in planes parallel to their other
     * faces, which the odd axis keeps twice the radius from. From there the balls' centres keep to that plane and that
     * distance: a circle round the odd axis where it is square to `s`, sweeping a torus, and an ellipse where it is not,
     * sweeping a pipe.
     */
    private fun rounded(radius: Double): Joint {
        val oddAxis = checkNotNull(odd.axis)
        val oddCylinder = odd.surface as Cylinder
        val touch = { sweep: Sweep, ball: Vec3, face: Face -> ball + outwardNormal(face) * (if (sweep.convex) radius else -radius) }
        val feet = pair.map { sweep ->
            nearestTo(checkNotNull(sweep.axis), oddAxis).also { foot ->
                requireOnEdge(sweep, foot, radius)
                val away = (foot - oddAxis.origin).let { it - oddAxis.direction * (it dot oddAxis.direction) }.length
                if (abs(away - 2 * radius) > tolerance.linear) {
                    fail(FailureKind.INVALID_RESULT, "a fillet does not come round the odd one at its corner", listOf(vertex.position))
                }
            }
        }
        val onS = pair.zip(feet) { sweep, foot -> Vertex(touch(sweep, foot, s)) }
        val onOthers = pair.zip(feet) { sweep, foot ->
            Vertex(touch(sweep, foot, sweep.other(s))).also {
                requireOnEdge(odd, it.position, radius)
                requireMeets(it.position, oddCylinder.point(oddCylinder.parameters(foot)))
            }
        }
        val pairArcs = pair.indices.map { i ->
            val circle = Circle(Frame.fromZ(feet[i], pair[i].direction), radius)
            along(circle, onS[i], onOthers[i], nearestOnEdge(pair[i], feet[i]))
        }
        val centres = Plane(Frame.fromZ(planeOf(s).frame.origin - towardS * radius, normal))
        val path = section(Cylinder(Frame.fromZ(oddAxis.origin, oddAxis.direction), 2 * radius), centres, tolerance)
        val pieces = Rolled(onS, onOthers, pairArcs, radius)
        return if (path is Circle) pieces.torus(path) else pieces.pipe(path, oddCylinder)
    }

    /** The pair's ends round the odd fillet, where their balls start round it, rolling on `s`. */
    private inner class Rolled(val onS: List<Vertex>, val onOthers: List<Vertex>, val pairArcs: List<Edge>, val radius: Double) {
        /** Round a circle: the odd fillet ends on its section there, and the balls touch `s` along a circle twice as wide. */
        fun torus(path: Circle): Joint {
            val centre = path.frame.origin
            val oddArc = along(Circle(Frame.fromZ(centre, odd.direction), radius), onOthers[0], onOthers[1], nearestOnEdge(odd, centre))
            val footArc = along(Circle(Frame.fromZ(centre + towardS * radius, normal), 2 * radius), onS[0], onS[1], vertex.position)
            val towardVertex = (vertex.position - centre).let { it - towardS * (it dot towardS) }.normalized()
            // The patch lies about u = pi, away from the seam, between v = pi/2, where it touches s, and v = pi, the odd cylinder.
            val torus = Torus(Frame.fromZ(centre, towardS, -towardVertex), 2 * radius, radius, 0.0)
            val patch = Face(torus, pairConvex, listOf(closedLoop(pairArcs + oddArc + footArc, torus, pairConvex)), cornerName(faces))
            return Pieces(onS, onOthers, pairArcs, oddArc, footArc).joint(patch)
        }

        /**
         * Round an ellipse: the balls touch `s` along the ellipse moved onto it and the odd cylinder along the path's
         * nearest points on it, where the odd fillet now ends.
         */
        fun pipe(path: Curve, oddCylinder: Cylinder): Joint {
            val moved = when (path) {
                is Ellipse -> path.copy(frame = path.frame.copy(origin = path.frame.origin + towardS * radius))
                else -> notBuilt("blends of both kinds meeting at a corner along this path")
            }
            val footArc = along(moved, onS[0], onS[1], vertex.position)
            val oddEnd = along(ContactCurve(path, oddCylinder), onOthers[0], onOthers[1], vertex.position)
            // Seamed half a turn from the middle of the patch's span round the tube, from s to the odd cylinder.
            val probe = Pipe(path, radius, s.surface, -PI)
            val from = probe.parameters(onS[0].position).y
            val pipe = probe.copy(seam = from + wrapped(probe.parameters(onOthers[0].position).y - from, -PI, TWO_PI) / 2 - PI)
            val patch = Face(pipe, pairConvex, listOf(closedLoop(pairArcs + oddEnd + footArc, pipe, pairConvex)), cornerName(faces))
            return Pieces(onS, onOthers, pairArcs, oddEnd, footArc).joint(patch)
        }
    }

    /** The point of [line] nearest [other], where the two lines' common perpendicular meets it. */
    private fun nearestTo(line: Line, other: Line): Vec3 {
        val bend = line.direction dot other.direction
        val apart = line.origin - other.origin
        val square = 1.0 - bend * bend
        if (square <= tolerance.angular * tolerance.angular) {
            fail(FailureKind.INVALID_INPUT, "two fillets at a corner run side by side", listOf(vertex.position))
        }
        return line.point((bend * (other.direction dot apart) - (line.direction dot apart)) / square)
    }

    /**
     * The facet is the chamfer between `s` and the odd chamfer's plane, which is square to `s`: it touches the odd plane
     * where the plane at the distance from `s` crosses it, and `s` the distance in from their line; the pair's chamfers
     * meet it in mitres from where their contacts on `s` cross its own to where they reach the odd plane.
     */
    private fun chamfered(distance: Double): Joint {
        val oddPlane = odd.surface as Plane
        val level = Plane(Frame.fromZ(planeOf(s).frame.origin - towardS * distance, normal))
        val tops = pair.map { sweep ->
            crossing(odd.contact(sweep.other(s)), level, tolerance).also { top ->
                requireOnEdge(odd, top, distance)
                requireMeets(top, sweep.contact(sweep.other(s)).let { it.point(it.parameter(top)) })
            }
        }
        val run = (tops[1] - tops[0]).normalized()
        // Into s from the odd plane's line on it: away from the material a convex odd chamfer leaves, into what a concave one adds.
        val intoS = oddPlane.frame.z * (if (pairConvex) -1.0 else 1.0)
        val inner = Line(tops[0] + towardS * distance + intoS * distance, run)
        val feet = pair.map { sweep -> meet(sweep.contact(s), inner, tolerance).also { requireOnEdge(sweep, it, distance) } }
        val (onS, onOthers) = feet.map(::Vertex) to tops.map(::Vertex)
        val mitres = pair.indices.map { segment(onS[it], onOthers[it]) }
        val oddEnd = segment(onOthers[0], onOthers[1])
        val onFace = segment(onS[1], onS[0])
        val outward = (normal + oddPlane.frame.z).normalized()
        val plane = Plane(Frame.fromZ(tops[0], outward))
        if (feet.any { abs(plane.signedDistance(it)) > tolerance.linear }) {
            fail(FailureKind.INVALID_RESULT, "a chamfer facet's corners do not lie in one plane", listOf(vertex.position))
        }
        val facet = Face(plane, true, listOf(closedLoop(mitres + oddEnd + onFace, plane, true)), cornerName(faces))
        return Pieces(onS, onOthers, mitres, oddEnd, onFace).joint(facet)
    }

    /**
     * Where the pair's contacts end on `s` and on their other faces, the pair's ends [pairEnds] and the odd one's
     * [oddEnd], and the corner face's edge [onFace] on `s`.
     */
    private inner class Pieces(
        val onS: List<Vertex>,
        val onOthers: List<Vertex>,
        val pairEnds: List<Edge>,
        val oddEnd: Edge,
        val onFace: Edge,
    ) {
        fun joint(corner: Face): Joint {
            val contacts = pair.indices.flatMap { i ->
                val other = pair[i].other(s)
                listOf((pair[i].edge to s) to onS[i], (pair[i].edge to other) to onOthers[i], (odd.edge to other) to onOthers[i])
            }.toMap()
            return Joint(
                contacts = contacts,
                links = mapOf(s to listOf(onFace)),
                blendEnds = pair.indices.associate { pair[it].edge to listOf(pairEnds[it]) } + (odd.edge to listOf(oddEnd)),
                corners = listOf(corner),
            )
        }
    }

    private fun requireMeets(a: Vec3, b: Vec3) {
        if (a.distanceTo(b) > tolerance.linear) {
            fail(FailureKind.INVALID_RESULT, "a blend and the odd one end apart at their corner", listOf(a))
        }
    }

    /** A blend whose end at this corner, through [point], falls past its edge's other end is too large. */
    private fun requireOnEdge(sweep: Sweep, point: Vec3, size: Double) {
        val at = lineOf(sweep.edge).parameter(point)
        if (at < sweep.edge.start - tolerance.linear || at > sweep.edge.end + tolerance.linear) {
            fail(
                FailureKind.INVALID_INPUT,
                Message.say(
                    "blends of ${sweep.section.noun} {} meeting at this corner reach past the end of an edge",
                    Message.Size.Length(size),
                ),
                listOf(vertex.position),
                faces.map(Face::name),
                fix = Message.of("use a smaller ${sweep.section.noun}"),
            )
        }
    }

    /** The point of [sweep]'s edge beside [ball]: the arc a fillet's section takes is the one nearer its edge. */
    private fun nearestOnEdge(sweep: Sweep, ball: Vec3): Vec3 = lineOf(sweep.edge).let { it.point(it.parameter(ball)) }

    private fun notBuilt(what: String): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "$what is not built yet", listOf(vertex.position), faces.map(Face::name))
}
