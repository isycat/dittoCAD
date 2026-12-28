package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.reversedU
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs
import kotlin.math.sqrt

/** A flat band between equal rounds disappears at the circle halfway between their centres. */
internal class BandRounds(private val body: Body, private val tolerance: Tolerance) {
    fun continued(band: Face, across: (Edge) -> List<Face> = body::facesOn): Body? {
        if (band.surface !is Plane || band.loops.size != 1 || band.loops.first().coedges.size != CORNERS) return null
        val rims = band.edges.filter { it.curve is Circle }.takeIf { it.size == 2 } ?: return null
        val sides = rims.map { edge -> across(edge).singleOrNull { it !== band } ?: return null }
        val inner = sides.singleOrNull { it.surface is BSplineSurface } ?: return null
        val outer = sides.first { it !== inner }.surface as? Torus ?: return null
        val (arc, other) = (if (sides.first() === inner) rims else rims.reversed()).map { it.curve as Circle }
        val past = pastTheTop(outer, arc, other) ?: return null
        val horn = Horn(outer.frame.origin, arc.frame.origin - outer.frame.origin, tolerance)
        val surface = horn.continued(inner.surface as BSplineSurface, past) ?: return null
        val face = Face(surface, inner.forward, inner.loops, inner.name, inner.origins)
        return carriedBody(body, mapOf(inner to listOf(face)), emptyList())
    }

    /** Half the band's width over the rounds' radius, where the two rounds are equal and touch the band along [arc] and [other]. */
    private fun pastTheTop(outer: Torus, arc: Circle, other: Circle): Double? {
        val radius = outer.minor
        val axis = arc.frame.origin - outer.frame.origin
        val equal = listOf(arc.radius - radius, other.radius - outer.major, axis.length - radius).all { abs(it) <= tolerance.linear }
        val centred = other.frame.origin.distanceTo(arc.frame.origin) <= tolerance.linear &&
            (axis cross outer.frame.z).length <= tolerance.linear
        val gap = (outer.major - radius) / 2
        val narrow = radius > tolerance.linear && gap > tolerance.linear && gap < radius
        return if (narrow && equal && centred) gap / radius else null
    }

    private companion object {
        const val CORNERS = 4
    }

    private class Horn(val pole: Vec3, val axis: Vec3, val tolerance: Tolerance) {
        private val top = pole + axis
        private val radius = axis.length

        fun continued(surface: BSplineSurface, past: Double): BSplineSurface? {
            val quadratic = surface.degreeU == 2 && surface.degreeV == 2 && surface.weights != null
            if (!quadratic || !singleSpan(surface.knotsU, 2) || !singleSpan(surface.knotsV, 2)) return null
            return along(surface, past) ?: along(surface.transposed(), past)?.transposed()
        }

        // The one span of a clamped curve has each end's knot once more than its degree.
        private fun singleSpan(knots: List<Double>, degree: Int): Boolean {
            val (first, last) = knots.take(degree + 1) to knots.drop(degree + 1)
            return first.size == last.size && first.distinct().size == 1 && last.distinct().size == 1
        }

        private fun along(surface: BSplineSurface, past: Double): BSplineSurface? =
            extended(surface, past) ?: extended(surface.reversedU(), past)?.reversedU()

        private fun extended(surface: BSplineSurface, past: Double): BSplineSurface? {
            val weights = surface.weights ?: return null
            val (rim, middle, end) = surface.net
            if (end.any { it.distanceTo(pole) > tolerance.linear } || middle.any { it.distanceTo(top) > tolerance.linear }) return null
            val row = weights.first()
            val quarter = row.indices.all { j ->
                abs(weights[1][j] / row[j] - sqrt(0.5)) <= tolerance.angular &&
                    abs(weights[2][j] / row[j] - 1.0) <= tolerance.angular
            }
            if (!quarter || !circle(rim, row)) return null
            // The new section subtends an angle with cosine -past. Its middle pole lies at the tangents' intersection.
            val rise = sqrt(1.0 - past * past)
            val edge = rim.map { pole + axis * rise + (it - top) * (1.0 + past) }
            val tangent = middle.map { pole + axis * (rise / (1.0 - past)) }
            val scaled = row.map { it * sqrt((1.0 - past) / 2) }
            return surface.copy(net = listOf(edge, tangent, end), weights = listOf(row, scaled, row))
        }

        private fun circle(rim: List<Vec3>, weights: List<Double>): Boolean {
            val (a, b, c) = rim.map { it - top }
            val fit = tolerance.linear
            return rim.all { abs((it - top) dot axis) <= fit * radius } &&
                abs(a.length - radius) <= fit && abs(c.length - radius) <= fit &&
                abs(a dot (b - a)) <= fit * radius && abs(c dot (b - c)) <= fit * radius &&
                abs(weights.last() / weights.first() - 1.0) <= tolerance.angular &&
                abs(b.length * weights[1] / weights.first() - radius) <= fit
        }
    }
}
