package dittocad.kernel.check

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
         * integrand along v. Both integrals are Gauss–Legendre, which is exact for the polynomial integrands of planes
         * and converges spectrally for the trigonometric ones of curved surfaces.
         */
        fun of(body: Body): MassProperties {
            var volume = 0.0
            var area = 0.0
            var moment = Vec3.ZERO
            for (face in body.faces) {
                val sense = if (face.forward) 1.0 else -1.0
                volume -= face.boundaryIntegral { uv -> face.volumeIntegrand(uv) }
                area -= sense * face.boundaryIntegral { uv -> face.areaElement(uv) }
                moment -= Vec3(
                    face.boundaryIntegral { uv -> face.momentIntegrand(uv).x },
                    face.boundaryIntegral { uv -> face.momentIntegrand(uv).y },
                    face.boundaryIntegral { uv -> face.momentIntegrand(uv).z },
                )
            }
            val centroid = if (volume == 0.0) Vec3.ZERO else moment / volume
            return MassProperties(volume, area, centroid)
        }
    }
}

private fun Face.areaElement(uv: Vec2): Double {
    val (du, dv) = surface.derivatives(uv)
    return (du cross dv).length
}

/** The divergence theorem with the field `p / 3`, whose divergence is one. */
private fun Face.volumeIntegrand(uv: Vec2): Double {
    val (du, dv) = surface.derivatives(uv)
    return (surface.point(uv) dot (du cross dv)) / SPACE_DIMENSIONS
}

private const val SPACE_DIMENSIONS = 3.0

/** The divergence theorem with the fields `x² / 2`, `y² / 2` and `z² / 2`, one per component of `∫ p dV`. */
private fun Face.momentIntegrand(uv: Vec2): Vec3 {
    val (du, dv) = surface.derivatives(uv)
    val element = du cross dv
    val p = surface.point(uv)
    return Vec3(p.x * p.x * element.x, p.y * p.y * element.y, p.z * p.z * element.z) / 2.0
}

/** `∮ H(u, v) du` around every loop, with `H(u, v) = ∫ g(u, s) ds` from `s = 0` to `v`, in the loops' stored direction. */
private fun Face.boundaryIntegral(integrand: (Vec2) -> Double): Double = loops.sumOf { loop ->
    loop.coedges.sumOf { coedge -> coedgeIntegral(coedge, integrand) }
}

private fun Face.coedgeIntegral(coedge: Coedge, integrand: (Vec2) -> Double): Double {
    val curve = coedge.edge.curve
    val from = coedge.startParameter
    val to = coedge.endParameter
    val pieces = max(1, ceil(abs(to - from) / (if (curve.period == null) Double.MAX_VALUE else PI / 4.0)).toInt())
    var total = 0.0
    for (piece in 0 until pieces) {
        val a = from + (to - from) * piece / pieces
        val b = from + (to - from) * (piece + 1) / pieces
        total += gauss(a, b, OUTER_NODES) { t ->
            val p = curve.point(t)
            val uv = surface.parameters(p)
            val du = surface.uRate(uv, curve.derivative(t))
            if (du == 0.0) 0.0 else du * gauss(0.0, uv.y, INNER_NODES) { v -> integrand(Vec2(uv.x, v)) }
        }
    }
    return total
}

private const val OUTER_NODES = 16
private const val INNER_NODES = 8

/** The integral of [f] from [a] to [b] by Gauss–Legendre quadrature with [nodes] points. */
private fun gauss(a: Double, b: Double, nodes: Int, f: (Double) -> Double): Double {
    val rule = if (nodes == INNER_NODES) EIGHT_POINT else SIXTEEN_POINT
    val half = (b - a) * 0.5
    val mid = (a + b) * 0.5
    var sum = 0.0
    for ((x, w) in rule) sum += w * (f(mid + half * x) + f(mid - half * x))
    return sum * half
}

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
