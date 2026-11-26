package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3

/**
 * Whether every point of this surface lies within the tolerance of [quadric], a plane, a cylinder or a sphere, proven:
 * a file writes a cylinder's wall as a B-spline that lies on it to the file's accuracy, and the two meet over the whole
 * patch, not in a curve ([Keeping]).
 */
internal fun BSplineSurface.liesOn(quadric: Surface, tolerance: Tolerance): Boolean =
    Levels.of(quadric, tolerance)?.let { levels -> Keeping(this, levels).let { keeping -> levels.forms.all(keeping::keeps) } } ?: false

/**
 * Whether no point of this surface lies further than the tolerance on one side of [quadric], proven ([Keeping]): it
 * touches the quadric at most, and crosses it nowhere. A round a file writes where a hole's wall meets its rim, the wall
 * lying on a pin's cylinder, rests on that cylinder along the wall's edge and leaves it, and was searched for a curve
 * all along that edge, several times over and seconds each, its curves ending off the vertices made where they stop.
 */
internal fun BSplineSurface.keepsToOneSideOf(quadric: Surface, tolerance: Tolerance): Boolean =
    Levels.of(quadric, tolerance)?.let { levels -> Keeping(this, levels).let { keeping -> levels.forms.any(keeping::keeps) } } ?: false

/**
 * Whether every point of a surface keeps a form of a quadric's [levels] at or above nought, proven: a point within the
 * tolerance of a quadric holds its implicit value between two levels, and that value along a Bézier piece of the
 * surface, the homogeneous net put into the quadric's form, is a polynomial whose Bernstein coefficients bound it. A
 * piece not proven by them is halved both ways, which brings its coefficients nearer its values; a point of it outside
 * the levels is a point that does not keep them. A piece no wider than the model's resolution and still not proven is
 * not taken to keep them.
 */
private class Keeping(private val surface: BSplineSurface, private val levels: Levels) {
    /** Its Bézier patches, each of (degreeU + 1) by (degreeV + 1) points; null where a weight is not above nought. */
    private val pieces: List<List<List<Homogeneous>>>? by lazy {
        with(surface) {
            val homogeneous = net.mapIndexed { i, row ->
                row.mapIndexed { j, p ->
                    val w = weights?.get(i)?.get(j) ?: 1.0
                    val local = levels.frame(p)
                    Homogeneous(local.x * w, local.y * w, local.z * w, w)
                }
            }
            if (homogeneous.any { row -> row.any { it.w <= 0.0 } }) return@lazy null
            val alongU = homogeneous.first().indices.map { j -> bezierPieces(degreeU, knotsU, homogeneous.map { it[j] }) }
            alongU.first().indices.flatMap { a ->
                val rows = (0..degreeU).map { i -> alongU.map { it[a][i] } }
                val split = rows.map { bezierPieces(degreeV, knotsV, it) }
                split.first().indices.map { b -> split.map { it[b] } }
            }
        }
    }

    fun keeps(form: (Homogeneous, Homogeneous) -> Double): Boolean = pieces?.all { holds(it, form) } == true

    private fun holds(patch: List<List<Homogeneous>>, form: (Homogeneous, Homogeneous) -> Double): Boolean {
        val coefficients = product(patch, form)
        if (coefficients.all { row -> row.all { it >= 0.0 } }) return true
        val (first, last) = coefficients.first() to coefficients.last()
        val corners = listOf(first.first(), first.last(), last.first(), last.last())
        if (corners.any { it < 0.0 } || wide(patch) <= Tolerance.DEFAULT.linear) return false
        return halves(patch).all { holds(it, form) }
    }
}

/** The forms a point within the tolerance of a quadric keeps at or above nought, in the quadric's own frame, homogeneous. */
private class Levels(val frame: (Vec3) -> Vec3, val forms: List<(Homogeneous, Homogeneous) -> Double>) {
    companion object {
        fun of(quadric: Surface, tolerance: Tolerance): Levels? {
            val t = tolerance.linear
            val plane = { a: Homogeneous, b: Homogeneous, sign: Double -> sign * (a.z * b.w + a.w * b.z) / 2 + t * a.w * b.w }
            return when (quadric) {
                is Plane -> Levels(quadric.frame::toLocal, listOf({ a, b -> plane(a, b, 1.0) }, { a, b -> plane(a, b, -1.0) }))
                is Cylinder -> round(quadric.frame::toLocal, quadric.radius, t) { a, b -> a.x * b.x + a.y * b.y }
                is Sphere -> round(quadric.frame::toLocal, quadric.radius, t) { a, b -> a.x * b.x + a.y * b.y + a.z * b.z }
                is Torus, is Cone, is Pipe, is Ruled, is SetbackPatch, is BSplineSurface, is OffsetSurface -> null
            }
        }

        /**
         * A round quadric's levels: its squared distance from the axis or the centre, [square], between those of
         * [radius] less and more the tolerance.
         */
        private fun round(frame: (Vec3) -> Vec3, radius: Double, t: Double, square: (Homogeneous, Homogeneous) -> Double): Levels? {
            if (t >= radius) return null
            val (low, high) = (radius - t) * (radius - t) to (radius + t) * (radius + t)
            return Levels(
                frame,
                listOf({ a, b -> square(a, b) - low * a.w * b.w }, { a, b -> high * a.w * b.w - square(a, b) }),
            )
        }
    }
}

/**
 * The Bernstein coefficients of [form] over a Bézier [patch]: the form of a product of two polynomials of degree
 * (p, q) is of degree (2p, 2q), each coefficient a weighted sum of the form of pairs of the patch's points.
 */
private fun product(patch: List<List<Homogeneous>>, form: (Homogeneous, Homogeneous) -> Double): List<List<Double>> {
    val (p, q) = patch.lastIndex to patch.first().lastIndex
    return (0..2 * p).map { u ->
        (0..2 * q).map { v ->
            (maxOf(0, u - p)..minOf(p, u)).sumOf { i ->
                (maxOf(0, v - q)..minOf(q, v)).sumOf { j ->
                    val share = choose(p, i) * choose(p, u - i) / choose(2 * p, u) * choose(q, j) * choose(q, v - j) / choose(2 * q, v)
                    share * form(patch[i][j], patch[u - i][v - j])
                }
            }
        }
    }
}

/** The four quarters of a Bézier patch, halved at the middle of its parameters each way by de Casteljau's steps. */
private fun halves(patch: List<List<Homogeneous>>): List<List<List<Homogeneous>>> {
    val (low, high) = patch.first().indices.map { j -> halved(patch.map { it[j] }) }.unzip()
    return listOf(low, high).flatMap { part ->
        val rows = part.first().indices.map { i -> part.map { it[i] } }
        val (first, second) = rows.map(::halved).unzip()
        listOf(first, second)
    }
}

/** A Bézier curve's points halved at its middle: the two halves' points. */
private fun halved(points: List<Homogeneous>): Pair<List<Homogeneous>, List<Homogeneous>> {
    val steps = generateSequence(points) { row -> row.zipWithNext(Homogeneous::middle).takeIf { it.isNotEmpty() } }
        .toList()
    return steps.map { it.first() } to steps.map { it.last() }.reversed()
}

/** How wide a patch's points spread, the largest of their spreads along the axes. */
private fun wide(patch: List<List<Homogeneous>>): Double {
    val points = patch.flatten().map { it.point }
    return listOf(Vec3::x, Vec3::y, Vec3::z).maxOf { axis -> points.maxOf(axis) - points.minOf(axis) }
}

/**
 * The Bézier pieces of a B-spline of [degree] over [knots] with [points]: knots inserted until each one inside the
 * span, and each end, is [degree] times over, by Boehm's steps; each piece is the points of one span between knots.
 */
private fun bezierPieces(degree: Int, knots: List<Double>, points: List<Homogeneous>): List<List<Homogeneous>> {
    val (start, end) = knots[degree] to knots[knots.size - degree - 1]
    val (k, pts) = knots.filter { it in start..end }.distinct().fold(knots to points) { (k, pts), t ->
        (k.count { it == t } until degree).fold(k to pts) { (kk, pp), _ -> inserted(degree, kk, pp, t) }
    }
    return k.indices.filter { s -> s >= degree && s < k.size - degree - 1 && k[s] < k[s + 1] }.map { s -> pts.subList(s - degree, s + 1) }
}

/** [knots] and [points] with [t] inserted once more. */
private fun inserted(degree: Int, knots: List<Double>, points: List<Homogeneous>, t: Double): Pair<List<Double>, List<Homogeneous>> {
    val span = knots.indexOfLast { it <= t }.coerceAtMost(knots.size - degree - 2)
    val many = knots.count { it == t }
    val made = List(points.size + 1) { i ->
        when {
            i <= span - degree -> points[i]
            i <= span - many -> {
                val share = (t - knots[i]) / (knots[i + degree] - knots[i])
                points[i - 1].between(points[i], share)
            }
            else -> points[i - 1]
        }
    }
    return knots.subList(0, span + 1) + t + knots.subList(span + 1, knots.size) to made
}

private fun choose(n: Int, k: Int): Double = (1..k).fold(1.0) { product, i -> product * (n - k + i) / i }

/** A point of a rational net as its weight carries it: its coordinates times the weight, and the weight. */
private class Homogeneous(val x: Double, val y: Double, val z: Double, val w: Double) {
    val point: Vec3 get() = Vec3(x / w, y / w, z / w)

    /** The point halfway from this one to [other]. */
    fun middle(other: Homogeneous) = Homogeneous((x + other.x) / 2, (y + other.y) / 2, (z + other.z) / 2, (w + other.w) / 2)

    /** The point [share] of the way from this one to [other]. */
    fun between(other: Homogeneous, share: Double) = Homogeneous(
        x + (other.x - x) * share,
        y + (other.y - y) * share,
        z + (other.z - z) * share,
        w + (other.w - w) * share,
    )
}
