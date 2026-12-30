package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.pow

/**
 * A leg that carries the profile [length] along [axis], a unit direction through [centre], while turning it [turn]
 * radians right-handed about that line, evenly all along: a screw motion. An arc of the profile round the axis sweeps
 * a cylinder; any other piece sweeps a B-spline surface whose rows along the leg are the piece carried to each of
 * [rows] places ([rowsFor]) and between them follow the motion as a cubic matching its point and direction at each,
 * as do the edges its corners run along, so the faces either side of an edge share it exactly.
 */
internal class Screw(
    override val before: Transform,
    private val centre: Vec3,
    private val axis: Vec3,
    private val length: Double,
    private val turn: Double,
    private val rows: Int,
) : Leg {

    override fun motion(part: Double): Transform = carried(part) after before

    /** The motion from where the leg starts to [part] of the way along it. */
    private fun carried(part: Double): Transform =
        Transform.translation(axis * (length * part)) after Transform.rotation(axis, turn * part, centre)

    private val step: Double = 1.0 / rows
    private val at: Array<Transform> = Array(rows + 1) { carried(it * step) }
    private val origins: Array<Vec3> = Array(rows + 1) { centre + axis * (length * it * step) }
    private val along: Vec3 = axis * length
    private val tangentScale: Double = step / CUBIC
    private val controlCount: Int = CUBIC * rows + 1

    /** The rows of control points [p], where the leg starts, gives along it: a cubic's piece to each row. */
    private fun carriedRow(p: Vec3): List<Vec3> {
        val out = ArrayList<Vec3>(controlCount)
        var q = at[0].point(p)
        var s = ((axis cross (q - origins[0])) * turn + along) * tangentScale
        out.add(q)
        for (k in 0 until rows) {
            val nextQ = at[k + 1].point(p)
            val nextS = ((axis cross (nextQ - origins[k + 1])) * turn + along) * tangentScale
            out.add(q + s)
            out.add(nextQ - nextS)
            out.add(nextQ)
            q = nextQ
            s = nextS
        }
        return out
    }

    private val knots: List<Double> = ArrayList<Double>(CUBIC * (rows + 1) + 2).apply {
        add(0.0)
        for (k in 0..rows) {
            val value = k.toDouble() / rows
            repeat(CUBIC) { add(value) }
        }
        add(1.0)
    }

    private fun onAxis(p: Vec3, tolerance: Tolerance) = ((p - centre) cross axis).length <= tolerance.linear

    override fun rail(start: Vertex, end: Vertex, tolerance: Tolerance): Edge {
        val p = start.position
        if (onAxis(p, tolerance)) return Edge(Line(p, axis), 0.0, length, start, end)
        return Edge(BSplineCurve(CUBIC, knots, carriedRow(p)), 0.0, 1.0, start, end)
    }

    override fun surfaceOf(piece: ProfilePiece, section: Frame, tolerance: Tolerance): Surface {
        val centreOf = piece.centre?.let(section::place)
        if (centreOf != null && onAxis(centreOf, tolerance) && (section.z cross axis).length <= tolerance.angular) {
            return Cylinder(section.copy(origin = centreOf), piece.centre.distanceTo(piece.from))
        }
        val curve = piece.across(section)
        val net = curve.points.map(::carriedRow)
        return BSplineSurface(curve.degree, CUBIC, curve.knots, knots, net, curve.weights?.map { w -> List(controlCount) { w } })
    }

    override fun holds(p: Vec3, tolerance: Tolerance): Boolean = false

    override fun splits(piece: ProfilePiece, section: Frame, tolerance: Tolerance): List<Vec2> = emptyList()

    companion object {
        /** How many rows keep a screw turning [turn] within a share of the tolerance of it, for a profile [reach] at most from its axis. */
        fun rowsFor(turn: Double, reach: Double, tolerance: Tolerance): Int =
            max(1, ceil(abs(turn) / (HERMITE * tolerance.linear * FIT_SHARE / max(reach, tolerance.linear)).pow(QUARTER)).toInt())

        private const val CUBIC = 3

        // A cubic matching a circle's point and direction at ends a turn t apart strays from it by about t⁴ / 384 of its radius.
        private const val HERMITE = 384.0
        private const val QUARTER = 0.25

        // The screw's rows keep within a tenth of the tolerance, so the faces on them are well within it.
        private const val FIT_SHARE = 0.1
    }
}
