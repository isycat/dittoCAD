package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A fillet along a straight edge between planar faces whose radius runs linearly from [from] at the edge's start to
 * [to] at its end. Each ball's centre lies on the wedge's bisector at a distance in proportion to its radius, so the
 * centres keep to a line and the balls' envelope is a cone, which touches each face along a straight line.
 */
internal class VaryingSweep(val edge: Edge, val forward: Face, val backward: Face, private val from: Double, private val to: Double) {
    private val direction = (edge.curve as Line).direction
    private val start = edge.startVertex.position
    private val end = edge.endVertex.position
    private val intoForward = outwardNormal(forward) cross direction
    private val intoBackward = direction cross outwardNormal(backward)
    private val half = acos((intoForward dot intoBackward).coerceIn(-1.0, 1.0)) / 2

    val convex: Boolean = (intoForward dot outwardNormal(backward)) < 0.0

    private val bisector = (intoForward + intoBackward).normalized()

    private fun centre(radius: Double, at: Vec3) = at + bisector * (radius / sin(half))

    private fun touch(face: Face, radius: Double, at: Vec3) =
        at + (if (face === forward) intoForward else intoBackward) * (radius / tan(half))

    /** The largest radius, which every distance at the ends scales with. */
    val size: Double get() = maxOf(from, to)

    /** Where the cone touches [face]: the line through its contacts at the edge's two ends, running the way the edge does. */
    fun contact(face: Face): Line {
        val (a, b) = touch(face, from, start) to touch(face, to, end)
        return Line(a, (b - a).normalized())
    }

    /** The cone the balls sweep: about their centres' line, its radius there the ball's over the cosine of its half-angle. */
    val surface: Cone = run {
        val (first, last) = centre(from, start) to centre(to, end)
        val rate = (to - from) / first.distanceTo(last)
        if (abs(rate) >= 1.0) {
            fail(
                FailureKind.INVALID_INPUT,
                "a fillet's radius changes faster along its edge than its balls can follow",
                listOf(edge.midpoint),
                listOf(forward.name, backward.name),
                remedy = "spread the change in radius over a longer edge",
            )
        }
        val cosine = sqrt(1.0 - rate * rate)
        Cone(Frame.fromZ(first, last - first, bisector), from / cosine, rate / cosine)
    }

    /** Whether the blend face's outward normal is the cone's natural one: away from its axis, for a convex fillet. */
    val surfaceForward: Boolean get() = convex
}
