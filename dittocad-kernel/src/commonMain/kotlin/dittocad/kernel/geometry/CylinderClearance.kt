package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sign

internal fun BSplineSurface.missesRoll(wall: Cylinder, distance: Double, fit: Tolerance): Boolean {
    val radius = wall.radius - abs(distance)
    if (radius <= fit.linear || !singleSpan(knotsU, degreeU) || !singleSpan(knotsV, degreeV)) return false
    return weights?.none { row -> row.any { it <= 0.0 } } != false && separated(wall, distance, radius, fit)
}

private fun BSplineSurface.separated(wall: Cylinder, distance: Double, radius: Double, fit: Tolerance): Boolean {
    val points = net.flatten()
    val axis = wall.frame.z
    val centre = wall.frame.origin
    // Project before choosing a supporting plane so moving along the cylinder cannot magnify a radial error.
    val across = points.map { (it - centre) cross axis }
    // A patch inside the cylinder cannot touch a ball on its outside.
    if (across.any { it.length >= wall.radius - fit.linear }) return false
    val from = across.reduce(Vec3::plus) / points.size.toDouble()
    if (from.length <= fit.linear) return false
    val direction = from.normalized()
    val side = axis cross direction
    val gap = across.map { (it dot direction) - radius - fit.linear }
    val w = weights?.flatten() ?: List(points.size) { 1.0 }
    val pole = net.firstOrNull { row -> row.all { it == row.first() } }?.first() ?: points.first()
    val data = points.flatMapIndexed { i, p ->
        val v = (p - pole) * w[i]
        listOf(v.x, v.y, v.z, w[i])
    }
    val h = BernsteinPatch(degreeU, degreeV, 4, data.toDoubleArray())
    val normal = h.tangent(true).crossPatch(h.tangent(false))
    return normal.beyondPlane(axis, side * distance, h, gap, w)
}

private fun singleSpan(knots: List<Double>, degree: Int): Boolean =
    knots.size == 2 * (degree + 1) && knots[degree] == knots.first() && knots[degree + 1] == knots.last()

// The tangent numerator is W dX − X dW for a weighted point (X,W).
private fun BernsteinPatch.tangent(u: Boolean): BernsteinPatch {
    val along = derivative(u, 1.0)
    val axes = TraceNumbers.AXES
    val terms = List(axes) { along.crossPart(it, this, axes) }
    val first = terms.first()
    return BernsteinPatch(first.p, first.q, axes, DoubleArray(first.c.size * axes) { terms[it % axes].c[it / axes] })
}

// The signed gap of the centre times W |N| is the weighted gap times |N| plus W times the normal's projection.
private fun BernsteinPatch.beyondPlane(axis: Vec3, shift: Vec3, h: BernsteinPatch, gap: List<Double>, w: List<Double>): Boolean {
    val ns = c.asList().chunked(3) { Vec3(it[0], it[1], it[2]) }
    fun bound(block: (Vec3) -> Double) = BernsteinPatch(p, q, 1, DoubleArray(ns.size) { block(ns[it]) })
    fun part(block: (Double) -> Double) = BernsteinPatch(h.p, h.q, 1, DoubleArray(w.size) { w[it] * block(gap[it]) })
    // For positive gaps a projection bounds |N| below. For negative ones use the control lengths, which bound it above.
    val up = axis * sign(ns.sumOf { it dot axis })
    val inside = part { minOf(it, 0.0) }.dot(bound { it.length })
    val outside = part { maxOf(it, 0.0) }.dot(bound { it dot up })
    val travel = part { 1.0 }.dot(bound { it dot shift })
    val size = part { 1.0 }.dot(bound { it.length })
    // At a collapsed border the normal numerator vanishes. The separation includes the fit, so holds in the limit.
    return size.c.any { it > 0.0 } && size.c.indices.all { i ->
        val lower = inside.c[i] + outside.c[i] + travel.c[i]
        lower > 0.0 || (lower == 0.0 && size.c[i] == 0.0)
    }
}
