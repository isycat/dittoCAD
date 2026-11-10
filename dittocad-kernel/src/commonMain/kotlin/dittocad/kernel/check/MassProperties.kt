package dittocad.kernel.check

import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.closing
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/** Volume, surface area and centroid of a solid, integrated over its exact faces. */
data class MassProperties(val volume: Double, val area: Double, val centroid: Vec3) {
    companion object {
        /**
         * Each face integrates over its parameter region by Green's theorem as `-∮ H du`, with `H` the integral of the
         * integrand along v. Both integrals are Gauss–Legendre, which converges spectrally for the trigonometric
         * integrands of curved surfaces. On a surface linear in v (planes, cylinders, cones) the integrands are
         * polynomials of degree three at most along v, and on a plane along a straight edge as well, so two points
         * integrate them exactly there.
         */
        fun of(body: Body): MassProperties {
            val total = body.faces.fold(Integrals.ZERO) { sum, face -> sum + face.boundaryIntegral() }
            val centroid = if (total.volume == 0.0) Vec3.ZERO else total.moment / total.volume
            return MassProperties(-total.volume, -total.area, centroid)
        }
    }
}

/** The integrals one point, piece or face contributes: volume, area and the first moment `∫ p dV`. */
private data class Integrals(val volume: Double, val area: Double, val moment: Vec3) {
    operator fun plus(other: Integrals) = Integrals(volume + other.volume, area + other.area, moment + other.moment)

    operator fun times(factor: Double) = Integrals(volume * factor, area * factor, moment * factor)

    companion object {
        val ZERO = Integrals(0.0, 0.0, Vec3.ZERO)
    }
}

/** The divergence theorem with the fields `p / 3` for volume and `x² / 2`, `y² / 2`, `z² / 2` for the moment. */
private fun Face.integrands(uv: Vec2): Integrals {
    val (du, dv) = surface.derivatives(uv)
    val element = du cross dv
    val p = surface.point(uv)
    return Integrals(
        volume = (p dot element) / SPACE_DIMENSIONS,
        area = if (forward) element.length else -element.length,
        moment = Vec3(p.x * p.x * element.x, p.y * p.y * element.y, p.z * p.z * element.z) / 2.0,
    )
}

/**
 * `∮ H(u, v) du` around every loop, with `H(u, v) = ∫ g(u, s) ds` from a fixed `s` to `v`, in the loops' stored
 * direction. The fixed `s` is where the surface closes to a point, if it does, and 0 otherwise: a face with a corner
 * there has no edge along that side of its parameters, and H is nothing along it.
 */
private fun Face.boundaryIntegral(): Integrals = loops
    .flatMap { it.coedges }
    .fold(Integrals.ZERO) { sum, coedge -> sum + coedgeIntegral(coedge) }

private fun Face.coedgeIntegral(coedge: Coedge): Integrals {
    val curve = coedge.edge.curve
    val from = coedge.startParameter
    val to = coedge.endParameter
    val along = if (surface is Plane && curve is Line) TWO_POINT else SIXTEEN_POINT
    val across = if (surface.linearInV) TWO_POINT else EIGHT_POINT
    val base = surface.closing()?.level ?: 0.0
    return breaks(curve, from, to).zipWithNext().fold(Integrals.ZERO) { sum, (a, b) ->
        sum + gauss(a, b, along) { t ->
            val uv = surface.parameters(curve.point(t))
            val du = surface.uRate(uv, curve.derivative(t))
            when {
                du == 0.0 -> Integrals.ZERO
                surface.linearInV -> gauss(base, uv.y, across) { v -> integrands(Vec2(uv.x, v)) } * du
                else -> acrossFrom(base, uv.y, across) { v -> integrands(Vec2(uv.x, v)) } * du
            }
        }
    }
}

/**
 * The parameters from [from] to [to] at which a curve's integral is split, each piece smooth: arcs of conics in turns of
 * at most [MAX_PIECE_ANGLE], a traced curve at its knots and halfway between them, a chamfer's cut where its edge is split.
 */
private fun breaks(curve: Curve, from: Double, to: Double): List<Double> = when (curve) {
    is NormalFoot -> breaks(curve.edge, from, to)
    is IntersectionCurve -> {
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val knots = curve.knots.flatMap { knot -> curve.period?.let { listOf(knot - it, knot, knot + it) } ?: listOf(knot) }
            .filter { it > low && it < high }
        val inner = (listOf(low) + knots.sorted() + high).zipWithNext { a, b -> listOf(a, (a + b) / 2) }.flatten().drop(1)
        val ordered = listOf(low) + inner + high
        if (from <= to) ordered else ordered.asReversed()
    }
    is TouchingBranch -> {
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val inner = (
            listOf(low) + curve.joins.filter {
                it > low && it < high
            } + high
            ).zipWithNext { a, b -> listOf(a, (a + b) / 2) }.flatten().drop(1)
        val ordered = listOf(low) + inner + high
        if (from <= to) ordered else ordered.asReversed()
    }
    is ContactCurve -> if (curve.period == null) {
        breaks(curve.spine, from, to)
    } else {
        val pieces = max(1, ceil(abs(to - from) / (checkNotNull(curve.period) / CONTACT_PIECES_PER_TURN)).toInt())
        List(pieces + 1) { from + (to - from) * it / pieces }
    }
    else -> {
        val pieces = curve.period?.let { max(1, ceil(abs(to - from) / MAX_PIECE_ANGLE).toInt()) } ?: 1
        List(pieces + 1) { from + (to - from) * it / pieces }
    }
}

private const val SPACE_DIMENSIONS = 3.0
private const val CONTACT_PIECES_PER_TURN = 64.0
private const val MAX_PIECE_ANGLE = PI / 4.0

/**
 * The integral of [f] from [from] to [to] by [rule], in pieces of at most [MAX_PIECE_ANGLE]: a torus's tube angle or a
 * sphere's latitude can run most of a turn, further than one rule integrates their sines and cosines exactly.
 */
private fun acrossFrom(from: Double, to: Double, rule: List<Pair<Double, Double>>, f: (Double) -> Integrals): Integrals {
    val pieces = max(1, ceil(abs(to - from) / MAX_PIECE_ANGLE).toInt())
    val step = (to - from) / pieces
    return (0 until pieces).fold(Integrals.ZERO) { sum, k -> sum + gauss(from + step * k, from + step * (k + 1), rule, f) }
}

/** The integral of [f] from [a] to [b] by the symmetric Gauss–Legendre [rule]. */
private fun gauss(a: Double, b: Double, rule: List<Pair<Double, Double>>, f: (Double) -> Integrals): Integrals {
    val half = (b - a) * 0.5
    val mid = (a + b) * 0.5
    return rule.fold(Integrals.ZERO) { sum, (x, w) -> sum + (f(mid + half * x) + f(mid - half * x)) * w } * half
}

/** The node and weight of the 2-point rule, positive half: exact for polynomials up to degree three. */
private val TWO_POINT = listOf(0.5773502691896258 to 1.0)

/** Nodes and weights of the 8-point rule, positive half. */
private val EIGHT_POINT = listOf(
    0.1834346424956498 to 0.3626837833783620,
    0.5255324099163290 to 0.3137066458778873,
    0.7966664774136267 to 0.2223810344533745,
    0.9602898564975363 to 0.1012285362903763,
)

/** Nodes and weights of the 16-point rule, positive half. */
private val SIXTEEN_POINT = listOf(
    0.0950125098376374 to 0.1894506104550685,
    0.2816035507792589 to 0.1826034150449236,
    0.4580167776572274 to 0.1691565193950025,
    0.6178762444026438 to 0.1495959888165767,
    0.7554044083550030 to 0.1246289712555339,
    0.8656312023878318 to 0.0951585116824928,
    0.9445750230732326 to 0.0622535239386479,
    0.9894009349916499 to 0.0271524594117541,
)
