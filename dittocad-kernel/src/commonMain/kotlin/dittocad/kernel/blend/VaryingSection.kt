package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.ChordSide
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.plainest
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

/**
 * A blend's section along one edge, as a cutter carries it: in each plane square to [path] the blend's own arc or line
 * from where it meets [first] to where it meets [second]. For a fillet [path] is its ball's centre path and the arc is
 * the ball's, of [radius]; for a chamfer it is the edge, and the line runs between the faces' cuts at the chamfer's
 * distance. Along a straight edge between flat faces the section is the same all along; along a curved one, as where a
 * slanted flat face meets a round upright along an ellipse, it changes as it goes. The cutter's sides stand on the
 * contacts and leave the body square to the chord between them ([lifted]).
 */
internal class VaryingSection private constructor(
    val edge: Edge,
    faces: Pair<Face, Face>,
    val size: Double,
    val surface: Surface,
    contacts: Pair<Curve, Curve>,
    val path: Curve = edge.curve,
    val radius: Double? = null,
) {
    val first: Face = faces.first
    val second: Face = faces.second
    val onFirst: Curve = contacts.first
    val onSecond: Curve = contacts.second

    /**
     * The parameter of the section through [p]: the one whose plane holds it. The path's nearest point is taken on by
     * Newton's steps on the plane's distance from [p], each step's rate measured across a small change of parameter.
     */
    fun at(p: Vec3): Double {
        val off = { t: Double -> (p - path.point(t)) dot path.derivative(t).normalized() }
        var t = path.parameter(p)
        repeat(SETTLING) {
            val f = off(t)
            if (kotlin.math.abs(f) <= SETTLED) return t
            val step = SETTLING_STEP * (1.0 + kotlin.math.abs(t))
            val rate = (off(t + step) - off(t - step)) / (2 * step)
            if (rate == 0.0) return t
            t -= f / rate
        }
        return t
    }

    /**
     * A chamfer's section along the same edge with [leaving], one of its faces, given way to [entering], the face it runs
     * on into smoothly across a seam: where the edge's normal planes reach that seam before the edge reaches its end,
     * from there on the chamfer cuts the face beyond it. Null for a fillet, whose ball rolls on from one face onto the
     * next where its path does, or where the cut does not fit there. The cut is followed only [over] the stretch of the
     * edge's parameter it is carried along: further round a closed edge the face may not reach it.
     */
    fun across(leaving: Face, entering: Face, over: ClosedFloatingPointRange<Double>): VaryingSection? = radius?.let { null } ?: bevelled(
        edge,
        if (first === leaving) entering else first,
        if (second === leaving) entering else second,
        size,
        SWAPPED,
        over,
    )

    /** The ball's centre in the section at [t], for a fillet. */
    fun centreAt(t: Double): Vec3? = radius?.let { path.point(t) }

    /**
     * The far curves of the cutter's sides off the first face and off the second, each [lift] out from its contact
     * square to the chord between the contacts ([ChordSide]), made for the stretch [over] of the path: away from a
     * fillet's ball centre, towards a chamfer's edge.
     */
    fun lifted(lift: Double, over: ClosedFloatingPointRange<Double>): Pair<Curve, Curve> =
        ChordSide(onFirst, onSecond, path, radius != null, lift, over).plainest() to
            ChordSide(onSecond, onFirst, path, radius != null, lift, over).plainest()

    /**
     * The section's span along [path] for [edge]: from the section through its start to the one through its end, the way
     * the edge runs past its middle round a closed path; the whole way round for a closed edge.
     */
    fun span(): ClosedFloatingPointRange<Double> {
        val (from, to, middle) = Triple(at(edge.startVertex.position), at(edge.endVertex.position), at(edge.midpoint))
        val period = path.period ?: return minOf(from, to)..maxOf(from, to)
        if (edge.isClosed) return from..from + period
        val ahead = wrapped(to - from, 0.0, period)
        return if (wrapped(middle - from, 0.0, period) < ahead) from..from + ahead else to..to + wrapped(from - to, 0.0, period)
    }

    companion object {
        /** How many Newton's steps settle a section through a point, how small a change of parameter measures their rate, and how near is settled. */
        private const val SETTLING = 30
        private const val SETTLING_STEP = 1e-7
        private const val SETTLED = 1e-12

        /** What a chamfer's band carried on past a seam is called while it is made: its faces are named by the chain's cutter. */
        private const val SWAPPED = "across"

        /** The fillet of [radius] along [edge] between [first] and [second], from the ball rolled there; null where none rolls. */
        fun rolled(edge: Edge, faces: Pair<Face, Face>, radius: Double, name: String, tolerance: Tolerance): VaryingSection? = outcomeOf {
            val (first, second) = faces
            val uses = listOf(first to Coedge(edge, true), second to Coedge(edge, false))
            val ball = RollingBall(edge, uses, Section.Round(radius), name, tolerance)
            val path = ball.path
            val (onFirst, onSecond) = footOf(path, first.surface, tolerance) to footOf(path, second.surface, tolerance)
            VaryingSection(edge, faces, radius, ball.surface, onFirst to onSecond, path, radius)
        }.orNull()

        /** The chamfer of [distance] along [edge] between [first] and [second]: each face cut at that distance in the edge's normal planes. */
        fun bevelled(
            edge: Edge,
            first: Face,
            second: Face,
            distance: Double,
            name: String,
            over: ClosedFloatingPointRange<Double>? = null,
        ): VaryingSection? = outcomeOf {
            val uses = listOf(first to Coedge(edge, true), second to Coedge(edge, false))
            val band = ChamferBand(edge, uses, distance, name, over)
            VaryingSection(edge, first to second, distance, band.surface, band.contactOn(first) to band.contactOn(second))
        }.orNull()

        /**
         * The blend along a straight edge whose section is the same all along ([Wedge]), where it runs on into curved
         * edges blended with it: its contacts, its lifted curves and its ball's centre path are lines, run by the edge's
         * own parameter, its fillet a cylinder and its chamfer a plane. [radius] is the fillet's, null for a chamfer.
         */
        fun straight(wedge: Wedge, radius: Double?): VaryingSection {
            val line = wedge.edge.curve as Line
            val direction = line.direction
            val centre = wedge.centre
            // Each line runs by the edge's own parameter, as a chamfer carried past a seam along it is found by it.
            val along = { at: Vec3 -> Line(at - direction * line.parameter(wedge.start), direction) }
            val path = along(centre ?: wedge.start)
            val (onFirst, onSecond) = along(wedge.onFirst) to along(wedge.onSecond)
            val surface: Surface = if (centre != null) {
                Cylinder(Frame.fromZ(centre, direction, centre - wedge.start), checkNotNull(radius))
            } else {
                Plane(Frame.fromZ(wedge.onFirst, direction cross (wedge.onSecond - wedge.onFirst), direction))
            }
            return VaryingSection(
                wedge.edge,
                wedge.first to wedge.second,
                radius ?: wedge.size,
                surface,
                onFirst to onSecond,
                path,
                radius,
            )
        }
    }
}
