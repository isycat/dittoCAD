package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3

/** The normal offset of a cone has the same generator directions, even where the offset folds. */
internal class ConeGenerators private constructor(private val tip: Vec3, directions: List<Vec3>) {
    // At a normal foot p - tip lies in the span of R and R × R'. Denominators of the rational directions cancel.
    private val tangents = directions.let { r ->
        val derivative = r.drop(1).mapIndexed { i, v -> v * (i + 1).toDouble() }
        product(r, product(r, derivative).dropLast(1))
    }

    fun nearest(surface: OffsetSurface, p: Vec3): Vec2? {
        val fromTip = p - tip
        val polynomial = tangents.map { it dot fromTip }
        val candidates = roots(polynomial)
        val places = candidates.mapNotNull { v ->
            val start = surface.base.point(Vec2(0.0, v))
            val ray = surface.base.point(Vec2(1.0, v)) - start
            val u = ((p - start) dot ray) / (ray dot ray)
            Vec2(u.coerceIn(0.0, 1.0), v).takeIf { u.isFinite() }
        }.associateWith { surface.point(it).distanceTo(p) }
        val nearby = places.filter { (uv, gap) ->
            gap <= Tolerance.DEFAULT.linear && (surface.normal(uv) dot surface.base.normal(uv)) > 0.0
        }
        return nearby.ifEmpty { places }.minByOrNull { it.value }?.key
    }

    companion object {
        fun of(base: BSplineSurface): ConeGenerators? {
            val cubic = 3
            val oneSpan = base.degreeU == 1 && base.degreeV == cubic && base.net.size == 2 && base.net.first().size == cubic + 1
            if (!oneSpan || !unit(base.knotsU) || !unit(base.knotsV)) return null
            return concurrent(base)
        }

        private fun concurrent(base: BSplineSurface): ConeGenerators? {
            if (base.weights?.first() != base.weights?.last()) return null
            val row = base.net.first()
            val across = row.last() - row.first()
            val along = row.zip(base.net.last()) { a, b -> b - a }
            val change = along.first() - along.last()
            val reach = (across dot change) / (change dot change)
            if (!reach.isFinite()) return null
            val tip = row.first() + along.first() * reach
            val same = row.zip(along).all { (point, way) ->
                tip.distanceTo(point + way * reach) <= Tolerance.DEFAULT.linear
            }
            return if (same) ConeGenerators(tip, controls(base, along)) else null
        }

        private fun unit(knots: List<Double>): Boolean {
            val middle = knots.size / 2
            return knots.first() == 0.0 && knots[middle - 1] == 0.0 && knots[middle] == 1.0 && knots.last() == 1.0
        }
    }
}

private fun controls(base: BSplineSurface, along: List<Vec3>): List<Vec3> {
    val n = base.degreeV
    val scale = (0 until n).runningFold(1.0) { w, i -> w * (n - i) / (i + 1) }
    return along.mapIndexed { i, way -> way * (scale[i] * (base.weights?.first()?.get(i) ?: 1.0)) }
}

private fun product(a: List<Vec3>, b: List<Vec3>): List<Vec3> = List(a.size + b.size - 1) { k ->
    (maxOf(0, k - b.lastIndex)..minOf(k, a.lastIndex)).fold(Vec3.ZERO) { acc, i -> acc + (a[i] cross b[k - i]) }
}

/** In the basis u^i (1-u)^(d-i). Include stationary points for multiple roots and the two boundary generators. */
private fun roots(c: List<Double>): List<Double> {
    if (c.size <= 1 || c.all { it >= 0.0 } || c.all { it <= 0.0 }) return listOf(0.0, 1.0)
    val d = c.zipWithNext().mapIndexed { i, (a, b) -> b * (i + 1) - a * (c.lastIndex - i) }
    val turns = roots(d)
    val point = { u: Double ->
        var value = c.first()
        var power = 1.0
        for (i in 1..c.lastIndex) {
            power *= u
            value = value * (1.0 - u) + c[i] * power
        }
        value
    }
    return turns.zipWithNext().flatMap { (a, b) ->
        if (point(a) * point(b) < 0.0) listOf(a, monotoneRoot(point, a, b)) else listOf(a)
    } + turns.last()
}
