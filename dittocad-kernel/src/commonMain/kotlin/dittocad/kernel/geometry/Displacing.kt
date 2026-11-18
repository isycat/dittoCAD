package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/** How firmly each control point is held to the move [displaced]'s guess gives it, beside the pull of the points asked for. */
private const val HELD = 1e-6

/**
 * This surface with each control point moved so that each of [targets], a point's parameters with how far that point
 * is to go, goes as near that as the net allows, the net otherwise moving as [guess] says of each control point. A
 * patch where rounds meet, its rims moved with the rounds, so follows its rims, and inside them goes as the moves
 * of the rounds round it say. The move of a point is linear in the moves of the control points, rational or not, so
 * one least-squares solve gives them all: a move that [guess] gives exactly is followed exactly.
 */
internal fun BSplineSurface.displaced(targets: List<Pair<Vec2, Vec3>>, guess: (Vec3) -> Vec3): BSplineSurface {
    val columns = net.first().size
    val (basisU, basisV) = Basis(degreeU, knotsU) to Basis(degreeV, knotsV)
    val moves = moves(net.flatten(), targets.map { (uv, by) -> shares(basisU, basisV, uv) to by }, guess)
    val moved = net.indices.map { i -> net[i].indices.map { j -> net[i][j] + moves[i * columns + j] } }
    return BSplineSurface(degreeU, degreeV, knotsU, knotsV, moved, weights)
}

/**
 * This curve with each control point moved so that each of [targets], a parameter with how far the point there is to
 * go, goes as near that as the control points allow, which otherwise move as [guess] says of each ([displaced]): a
 * patch's rim moved with it, its ends where its corners went.
 */
internal fun BSplineCurve.displaced(targets: List<Pair<Double, Vec3>>, guess: (Vec3) -> Vec3): BSplineCurve {
    val basis = Basis(degree, knots)
    val shares = { t: Double ->
        val f = basis.at(t, 0)
        val terms = (0..degree).map { a -> (f.span - degree + a).let { k -> k to f[0, a] * (weights?.get(k) ?: 1.0) } }
        terms.sumOf { it.second }.let { total -> terms.map { (k, share) -> k to share / total } }
    }
    val moves = moves(points, targets.map { (t, by) -> shares(t) to by }, guess)
    return BSplineCurve(degree, knots, points.indices.map { points[it] + moves[it] }, weights)
}

/**
 * How far each of [controls] moves so that each target, the controls' shares of a point with how far it is to go,
 * goes as near that as they allow, each control otherwise held lightly to how far [guess] says it goes.
 */
private fun moves(controls: List<Vec3>, targets: List<Pair<List<Pair<Int, Double>>, Vec3>>, guess: (Vec3) -> Vec3): Array<Vec3> {
    val count = controls.size
    val normal = DoubleArray(count * count)
    val right = Array(count) { Vec3.ZERO }
    targets.forEach { (shares, by) ->
        shares.forEach { (k, a) ->
            right[k] = right[k] + by * a
            shares.forEach { (l, b) -> normal[k * count + l] += a * b }
        }
    }
    val scale = (0 until count).maxOf { normal[it * count + it] }.takeIf { it > 0.0 }
        ?: fail(FailureKind.INVALID_INPUT, "a B-spline is displaced by no point of it")
    val held = HELD * scale
    for (k in 0 until count) normal[k * count + k] += held
    val lower = cholesky(normal, count)
    // Held to the guess, the points asked for are missed by as much as the hold pulls them off: each pass holds the
    // controls to where the last put them instead, until the points are met as nearly as the net allows, the
    // controls no point pulls on still where the guess has them.
    var at = Array(count) { k -> guess(controls[k]) }
    repeat(PASSES) {
        val next = solved(lower, Array(count) { k -> right[k] + at[k] * held }, count)
        val change = (0 until count).maxOf { next[it].distanceTo(at[it]) }
        at = next
        if (change <= SETTLED) return at
    }
    return at
}

/** How many passes [moves] makes at most, each holding the controls to where the last put them. */
private const val PASSES = 40

/** How little the controls move from one pass to the next, in millimetres, once they have settled. */
private const val SETTLED = 1e-12

/** Each control point not zero at [uv], by its index in the net read row by row, with its share of the point there. */
private fun BSplineSurface.shares(basisU: Basis, basisV: Basis, uv: Vec2): List<Pair<Int, Double>> {
    val columns = net.first().size
    val (fu, fv) = basisU.at(uv.x, 0) to basisV.at(uv.y, 0)
    val terms = (0..degreeU).flatMap { a ->
        (0..degreeV).map { b ->
            val (i, j) = fu.span - degreeU + a to fv.span - degreeV + b
            i * columns + j to fu[0, a] * fv[0, b] * (weights?.get(i)?.get(j) ?: 1.0)
        }
    }
    val total = terms.sumOf { it.second }
    return terms.map { (k, share) -> k to share / total }
}

/** The lower factor L of [a], symmetric and positive definite, [size] square and read row by row: `A = L Lᵀ`. */
private fun cholesky(a: DoubleArray, size: Int): DoubleArray {
    val lower = DoubleArray(size * size)
    for (i in 0 until size) {
        for (j in 0..i) {
            var sum = a[i * size + j]
            for (k in 0 until j) sum -= lower[i * size + k] * lower[j * size + k]
            lower[i * size + j] = if (i == j) {
                sqrt(sum.takeIf { it > 0.0 } ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "a patch's net cannot be moved to fit its rims"))
            } else {
                sum / lower[j * size + j]
            }
        }
    }
    return lower
}

/** The solution of `L Lᵀ x = b`, [lower] the factor [cholesky] gives. */
private fun solved(lower: DoubleArray, b: Array<Vec3>, size: Int): Array<Vec3> {
    val forward = Array(size) { Vec3.ZERO }
    for (i in 0 until size) {
        forward[i] = (b[i] - (0 until i).fold(Vec3.ZERO) { s, k -> s + forward[k] * lower[i * size + k] }) / lower[i * size + i]
    }
    val x = Array(size) { Vec3.ZERO }
    for (i in size - 1 downTo 0) {
        x[i] = (forward[i] - (i + 1 until size).fold(Vec3.ZERO) { s, k -> s + x[k] * lower[k * size + i] }) / lower[i * size + i]
    }
    return x
}

/**
 * This surface with a knot more at each of [alongU] and at each of [alongV]: the same points over the same
 * parameters, of a finer net, which can be moved to fit more closely ([displaced]).
 */
internal fun BSplineSurface.refined(alongU: List<Double>, alongV: List<Double>): BSplineSurface =
    alongV.fold(alongU.fold(this) { surface, t -> surface.withKnotAlongU(t) }.transposed()) { surface, t -> surface.withKnotAlongU(t) }
        .transposed()

/**
 * This surface with one knot more at [t] along u (Boehm): its rows of control points remade in their weights' space. A
 * [t] a rounding away from a knot it has is that knot: written as a knot of its own it would bound a piece too short to
 * hold its points, along which the surface's slope is out by the reciprocal of the rounding. Where that knot is written
 * as often as the degree already, the surface keeps no finer net there and stays as it is.
 */
private fun BSplineSurface.withKnotAlongU(t: Double): BSplineSurface {
    val near = knotsU.firstOrNull { abs(it - t) <= KNOT_ROUNDING * (knotsU.last() - knotsU.first()) }
    if (near != null && knotsU.count { it == near } >= degreeU) return this
    return withKnotAlongUAt(near ?: t)
}

private fun BSplineSurface.withKnotAlongUAt(t: Double): BSplineSurface {
    val lifted = net.indices.map { i -> net[i].indices.map { j -> (weights?.get(i)?.get(j) ?: 1.0).let { net[i][j] * it to it } } }
    val remade = Basis(degreeU, knotsU).inserting(t).mapIndexed { i, share ->
        val (here, before) = lifted.getOrNull(i).takeIf { share > 0.0 } to lifted.getOrNull(i - 1).takeIf { share < 1.0 }
        when {
            before == null -> checkNotNull(here)
            here == null -> before
            else -> here.zip(before) { (p, w), (q, x) -> p * share + q * (1.0 - share) to w * share + x * (1.0 - share) }
        }
    }
    return BSplineSurface(
        degreeU,
        degreeV,
        (knotsU + t).sorted(),
        knotsV,
        remade.map { row -> row.map { (p, w) -> p / w } },
        weights?.let { remade.map { row -> row.map { it.second } } },
    )
}

/** Knots this near, as a share of the span they lie in, differ by rounding alone. */
private const val KNOT_ROUNDING = 1e-12
