package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ConicalSpiral
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI

/**
 * A fillet along an open arc of a square rim whose radius runs linearly along it, from [from] at the edge's start to
 * [to] at its end. Each ball still touches the plane and the wall, so its centre lies its radius in from both, on a
 * spiral round the rim's axis, and the balls' envelope is a canal surface round that spiral; each contact is the feet
 * of the centres on its face. It ends at its corners like any other blend, cut there across its circles.
 */
internal class VaryingRim(val edge: Edge, uses: List<Pair<Face, Coedge>>, from: Double, to: Double) {
    private val circle = edge.curve as Circle
    private val onPlaneUse = uses.single { it.first.surface is Plane }
    private val onWallUse = uses.single { it.first.surface is Cylinder }
    val plane: Face = onPlaneUse.first
    val wall: Face = onWallUse.first
    private val point = circle.point(edge.start)
    private val radial = (point - circle.frame.origin).normalized()

    private fun travel(use: Coedge): Vec3 = circle.derivative(edge.start).normalized() * (if (use.forward) 1.0 else -1.0)

    private val intoPlane = outwardNormal(plane) cross travel(onPlaneUse.second)
    private val intoWall = wall.normalAt(point) cross travel(onWallUse.second)

    /** Whether the plane's face lies outside the circle (1) or inside it (-1), and whether the wall runs up the axis (1) or down. */
    private val outward = if ((intoPlane dot radial) > 0.0) 1.0 else -1.0
    private val up = if ((intoWall dot circle.frame.z) > 0.0) 1.0 else -1.0

    val convex: Boolean = (intoPlane dot wall.normalAt(point)) < 0.0

    /** The largest radius, which every distance at the ends scales with. */
    val size: Double = maxOf(from, to)

    private val rate = (to - from) / (edge.end - edge.start)
    private val atZero = from - rate * edge.start

    /** The balls' centres: the rim moved out by the radius across the plane's face and along the wall's. */
    private val spine = ConicalSpiral(
        Frame(circle.frame.origin, circle.frame.x, circle.frame.y),
        circle.radius + outward * atZero,
        outward * rate,
        up * atZero,
        up * rate,
        (edge.start - SPINE_REACH)..(edge.end + SPINE_REACH),
    )

    private val onPlane = ContactCurve(spine, plane.surface)
    private val onWall = ContactCurve(spine, wall.surface)

    /** Where the fillet touches [face], one of its two. */
    fun contactOn(face: Face): Curve = if (face === plane) onPlane else onWall

    /** The canal surface, its seam half a turn from the middle of the fillet's section. */
    val surface: Pipe = Pipe(spine, atZero, plane.surface, -PI, rate).let { probe ->
        val wallAngle = wrapped(probe.parameters(onWall.point(edge.start)).y, -PI, TWO_PI)
        probe.copy(seam = wallAngle / 2 - PI)
    }

    val surfaceForward: Boolean get() = convex

    private companion object {
        /** How far past its ends, in radians, the spiral runs, for the faces at the corners to cut it. */
        const val SPINE_REACH = PI / 4
    }
}
