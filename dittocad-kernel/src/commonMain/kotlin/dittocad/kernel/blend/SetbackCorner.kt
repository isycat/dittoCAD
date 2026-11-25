package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.PatchSide
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.PlaneSide
import dittocad.kernel.geometry.RulingSide
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex

/**
 * Three fillets at a corner of three planar faces, their balls of different radii there, each of varying radius or of
 * one: a set-back corner. Each fillet's cone or cylinder stops at a circle of its own, square to its axis, set back past
 * the points where its contacts cross its neighbours' on the faces it shares with them, by its radius there; on each
 * face a parabola joins the two contacts that end there, running along each and bending through the point where they
 * would cross. The six curves bound a [SetbackPatch], which leaves each circle along the surface's rulings and each
 * parabola square to it in its face, so it meets every fillet and face around it without a crease.
 */
internal class SetbackCorner(
    private val vertex: Vertex,
    private val blends: List<Ending>,
    private val faces: List<Face>,
    private val cornerName: (List<Face>) -> FaceName,
    private val tolerance: Tolerance,
) {
    private val names = faces.map(Face::name)

    private fun notBuilt(what: String): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "$what is not built yet", listOf(vertex.position), names)

    private fun line(blend: Ending, face: Face) = blend.contactOn(face) as? Line ?: notBuilt("a set-back corner of fillets on curved edges")

    /** The fillet's axis and how its radius grows along it: a cone's slope, a cylinder's none. */
    private fun axis(blend: Ending): Pair<Frame, Double> = when (val surface = blend.surface) {
        is Cone -> surface.frame to surface.slope
        is Cylinder -> surface.frame to 0.0
        else -> notBuilt("a set-back corner of blends other than fillets on straight edges")
    }

    private fun touching(face: Face) = blends.filter { it.first === face || it.second === face }

    private fun convex(blend: Ending): Boolean {
        val contact = line(blend, blend.first).origin
        val edge = lineOf(blend.edge)
        return (outwardNormal(blend.second) dot (contact - edge.point(edge.parameter(contact)))) < 0.0
    }

    /** Along [blend]'s axis, away from the corner. */
    private fun away(blend: Ending): Vec3 {
        val axis = axis(blend).first.z
        val far = if (blend.edge.startVertex === vertex) blend.edge.endVertex.position else blend.edge.startVertex.position
        return if ((axis dot (far - vertex.position)) > 0.0) axis else -axis
    }

    fun joint(): Joint {
        if (blends.map(::convex).distinct().size > 1) notBuilt("convex and concave fillets of different radii meeting at a corner")
        val crossings = faces.associateWith { face ->
            val (a, b) = touching(face)
            meet(line(a, face), line(b, face), tolerance)
        }
        val ends = blends.associateWith { blend -> trimmed(blend, crossings) }
        val order = cyclic()
        val sides = mutableListOf<PatchSide>()
        val edges = mutableListOf<Edge>()
        val links = mutableMapOf<Face, List<Edge>>()
        val blendEnds = mutableMapOf<Edge, List<Edge>>()
        for ((index, blend) in order.withIndex()) {
            val next = order[(index + 1) % order.size]
            val (enter, leave) = sharedFaces(order, index)
            val trim = ends.getValue(blend)
            val (arc, side) = circleSide(blend, trim, enter, leave)
            sides += side
            edges += arc
            blendEnds[blend.edge] = listOf(arc)
            val (curve, planeSide) = parabolaSide(
                leave,
                trim.vertices.getValue(leave),
                ends.getValue(next).vertices.getValue(leave),
                crossings.getValue(leave),
            )
            sides += planeSide
            edges += curve
            links[leave] = listOf(curve)
        }
        val scale = edges.sumOf { it.startVertex.position.distanceTo(it.endVertex.position) } / edges.size
        val patch = SetbackPatch(sides, scale)
        val outward = faces.fold(Vec3.ZERO) { sum, face -> sum + outwardNormal(face) }
        val forward = (patch.normal(Vec2(0.0, 0.0)) dot outward) > 0.0
        val face = Face(patch, forward, listOf(closedLoop(edges, patch, forward)), cornerName(faces))
        return Joint(
            contacts = ends.flatMap { (blend, trim) -> trim.vertices.map { (on, vertex) -> (blend.edge to on) to vertex } }.toMap(),
            links = links,
            blendEnds = blendEnds,
            corners = listOf(face),
        )
    }

    /** Where a fillet stops: the plane square to its axis there, and its contacts' ends on its two faces. */
    private class Trim(val plane: Plane, val vertices: Map<Face, Vertex>)

    /** Past both crossings of [blend]'s contacts with its neighbours', by the fillet's radius at each, whichever is farther. */
    private fun trimmed(blend: Ending, crossings: Map<Face, Vec3>): Trim {
        val frame = axis(blend).first
        val away = away(blend)
        val axisPoint = { p: Vec3 -> frame.origin + frame.z * ((p - frame.origin) dot frame.z) }
        val height = listOf(blend.first, blend.second).maxOf { face ->
            val crossing = crossings.getValue(face)
            ((crossing - vertex.position) dot away) + crossing.distanceTo(axisPoint(crossing))
        }
        val far = if (blend.edge.startVertex === vertex) blend.edge.endVertex.position else blend.edge.startVertex.position
        if (height >= (far - vertex.position) dot away) {
            fail(
                FailureKind.INVALID_INPUT,
                "fillets of different radii meeting at this corner reach past the end of an edge",
                listOf(vertex.position),
                names,
                remedy = "use smaller radii",
            )
        }
        val plane = Plane(Frame.fromZ(vertex.position + away * height, away))
        return Trim(plane, listOf(blend.first, blend.second).associateWith { Vertex(crossing(line(blend, it), plane, tolerance)) })
    }

    /** The blends in turn round the corner, each sharing a face with the next. */
    private fun cyclic(): List<Ending> {
        val first = blends.first()
        val second = touching(first.second).single { it !== first }
        return listOf(first, second, blends.single { it !== first && it !== second })
    }

    /** The face [order]'s blend at [index] shares with the one before it, and the one it shares with the one after. */
    private fun sharedFaces(order: List<Ending>, index: Int): Pair<Face, Face> {
        val blend = order[index]
        val next = order[(index + 1) % order.size]
        val leave = listOf(blend.first, blend.second).single { it === next.first || it === next.second }
        val enter = if (leave === blend.first) blend.second else blend.first
        return enter to leave
    }

    /** The fillet's circle at the trim, from its end on [enter] to its end on [leave], round the side nearer its edge. */
    private fun circleSide(blend: Ending, trim: Trim, enter: Face, leave: Face): Pair<Edge, PatchSide> {
        val (frame, slope) = axis(blend)
        val (from, to) = trim.vertices.getValue(enter) to trim.vertices.getValue(leave)
        val centre = frame.origin + frame.z * ((from.position - frame.origin) dot frame.z)
        val circle = Circle(Frame.fromZ(centre, frame.z, from.position - centre), from.position.distanceTo(centre))
        if (to.position.distanceTo(centre) - circle.radius > tolerance.linear) {
            fail(FailureKind.INVALID_RESULT, "a fillet's contacts do not end on one circle of its surface", listOf(to.position), names)
        }
        val arc = along(circle, from, to, crossing(lineOf(blend.edge), trim.plane, tolerance))
        val (start, end) = if (arc.startVertex === from) arc.start to arc.end else arc.end to arc.start
        // The patch lies towards the corner: along the rulings against the axis where the axis leads away from it.
        val sign = if ((frame.z dot away(blend)) > 0.0) -1.0 else 1.0
        return arc to RulingSide(circle, start, end, slope, sign)
    }

    /** The parabola on [face] from [from] to [to], through the turn at [crossing], and the patch leaving it towards the crossing. */
    private fun parabolaSide(face: Face, from: Vertex, to: Vertex, crossing: Vec3): Pair<Edge, PatchSide> {
        val parabola = Parabola(from.position, crossing, to.position)
        val normal = planeOf(face).frame.z
        val middle = parabola.point(HALF)
        val sign = if (((normal cross parabola.derivative(HALF)) dot (crossing - middle)) > 0.0) 1.0 else -1.0
        return Edge(parabola, 0.0, 1.0, from, to) to PlaneSide(parabola, 0.0, 1.0, normal, sign)
    }

    private companion object {
        const val HALF = 0.5
    }
}
