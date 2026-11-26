package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.branchToward
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs

/** A convex fillet [core] and a concave one [wrapper] sharing face [s] at a corner. */
internal class Wrapping(val core: Sweep, val wrapper: Sweep, val s: Face)

/**
 * A concave fillet meeting a convex one on shared face `s` where the concave one's other face `y` is not square to the
 * convex one: the concave ball climbs onto the convex fillet as where they are square, its centre now running where the
 * cylinder both radii from the convex fillet's axis meets `y` moved out by the concave radius, an ellipse, so it sweeps
 * a pipe of that radius. The pipe touches the concave fillet's end ring, `y` along the path moved back onto it, and the convex fillet along
 * the path's nearest points on it; the convex fillet's other face `x` cuts it along a branch leaving the point where it
 * touches the pipe.
 */
internal class ObliqueWrap(
    private val vertex: Vertex,
    wrapping: Wrapping,
    private val between: (Face, Face) -> Edge,
    private val name: String,
    private val tolerance: Tolerance,
) {
    private val core = wrapping.core
    private val wrapper = wrapping.wrapper
    private val s = wrapping.s
    private val x = core.other(s)
    private val y = wrapper.other(s)
    private val names = listOf(s, x, y).map(Face::name)
    private val round = core.section.size
    private val ball = wrapper.section.size
    private val reach = maxOf(round, ball) * WRAP_REACH
    private val axis = checkNotNull(core.axis)
    private val frame = Frame.fromZ(axis.origin, axis.direction)
    private val wide = Cylinder(frame, round + ball)
    private val inward = if (core.convex) 1.0 else -1.0
    private val toX = outwardNormal(x) * inward

    /** Where the concave ball's centre, keeping to its own axis, comes both radii from the convex fillet's. */
    private val junction: Vec3 = run {
        val wrapperAxis = checkNotNull(wrapper.axis)
        val near = wrapperAxis.parameter(vertex.position)
        curveSurfaceContact(wrapperAxis, near - reach, near + reach, wide, tolerance).parameters.map(wrapperAxis::point)
            .minByOrNull { it.distanceTo(vertex.position) }
            ?: fail(
                FailureKind.INVALID_INPUT,
                "the concave fillet cannot reach over the convex one at their corner",
                listOf(vertex.position),
                names,
            )
    }

    /** From `y` towards the concave ball's centre. */
    private val up: Vec3 = (junction - y.surface.point(y.surface.parameters(junction))).normalized()

    private val start = Vertex(meet(core.contact(s), wrapper.contact(s), tolerance))
    private val onWall = Vertex(junction - up * ball)

    /** Where the ball's path is straight out from the convex fillet's axis towards `x`: there it touches the fillet on `x`. */
    private val node: Vertex = run {
        val rise = up dot axis.direction
        if (abs(rise) <= tolerance.angular) notBuilt("a concave fillet climbing a convex one along a straight path")
        Vertex(axis.point((up dot (junction - axis.origin - toX * (round + ball))) / rise) + toX * round)
    }

    private val path: Curve = section(wide, Plane(Frame.fromZ(junction, up)), tolerance)

    /** Where the ball's contact with `y` meets the edge between `x` and `y`. */
    private val foot: Vertex = run {
        val footCylinder = Cylinder(frame.copy(origin = frame.origin - up * ball), round + ball)
        val line = lineOf(between(x, y))
        val near = line.parameter(vertex.position)
        Vertex(
            curveSurfaceContact(line, near - reach, near + reach, footCylinder, tolerance).parameters.map(line::point)
                .filter { it.distanceTo(vertex.position) > tolerance.linear }
                .minByOrNull { it.distanceTo(vertex.position) }
                ?: fail(
                    FailureKind.INVALID_INPUT,
                    "the concave fillet's wall contact misses the edge at its corner",
                    listOf(vertex.position),
                    names,
                ),
        )
    }

    /** The pipe, seamed half a turn from the middle of the patch's angular span. */
    private val pipe: Pipe = Pipe(path, ball, y.surface, -PI).let { probe ->
        val from = probe.parameters(onWall.position).y
        probe.copy(seam = from + wrapped(probe.parameters(start.position).y - from, -PI, TWO_PI) / 2 - PI)
    }

    private fun shifted(curve: Curve, by: Vec3): Curve = when (curve) {
        is Ellipse -> curve.copy(frame = curve.frame.copy(origin = curve.frame.origin + by))
        is Circle -> curve.copy(frame = curve.frame.copy(origin = curve.frame.origin + by))
        else -> notBuilt("a concave fillet climbing a convex one along this path")
    }

    private fun middle(a: Vertex, b: Vertex) = (a.position + b.position) * HALF_WAY

    fun joint(): Joint {
        val region = Aabb(vertex.position - Vec3(reach, reach, reach), vertex.position + Vec3(reach, reach, reach))
        val branch = branchToward(Meeting(pipe, x.surface), Touch(pipe, x.surface, node.position), foot.position - node.position, region)
        val cut = along(branch, node, foot, middle(node, foot))
        val toS = outwardNormal(s) * inward
        val junctionArc = along(
            Circle(Frame.fromZ(junction, wrapper.direction), ball),
            start,
            onWall,
            junction - (toS + up).normalized() * ball,
        )
        val wallArc = along(shifted(path, up * -ball), onWall, foot, middle(onWall, foot))
        val equator = along(ContactCurve(path, Cylinder(frame, round)), start, node, middle(start, node))
        val patch = Face(
            pipe,
            wrapper.convex,
            listOf(closedLoop(listOf(junctionArc, wallArc, cut, equator), pipe, wrapper.convex)),
            FaceName(listOf(s, x, y).map { it.name.value }.sorted().joinToString("|", "$name[", "]")),
        )
        return Joint(
            ends = mapOf(between(x, y) to foot),
            contacts = mapOf(
                (core.edge to s) to start,
                (core.edge to x) to node,
                (wrapper.edge to s) to start,
                (wrapper.edge to y) to onWall,
            ),
            links = mapOf(x to listOf(cut), y to listOf(wallArc)),
            blendEnds = mapOf(core.edge to listOf(equator), wrapper.edge to listOf(junctionArc)),
            corners = listOf(patch),
        )
    }

    private fun notBuilt(what: String): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "$what is not built yet", listOf(vertex.position), names)

    private companion object {
        const val WRAP_REACH = 8.0
        const val HALF_WAY = 0.5
    }
}
