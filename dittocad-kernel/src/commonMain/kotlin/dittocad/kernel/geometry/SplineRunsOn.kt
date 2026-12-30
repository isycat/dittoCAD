package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.ulp

/**
 * The cylinder or cone this surface lies on within [within], or null where it lies on none: a file writes a cone's or a
 * cylinder's wall as a B-spline that follows it to the file's accuracy, and past its border such a surface is only its
 * slope carried straight on, a little off the wall it stands for. The one proposed is fitted to the surface's own
 * points and normals, a cylinder and, where its radius changes along the wall by more than [within], a cone, and the
 * plainer that lies that near is taken, the cylinder before the cone: a narrow strip of a cone lies as near the
 * cylinder that touches it along its length. It is given only where the surface's points gauged lie within [within] of
 * it and every point of the surface is proven to lie within [between] ([liesOn]).
 *
 * Every normal of a surface of revolution with straight sides makes one angle with its axis, so a cone's axis is the
 * direction the normals vary least along, and a cylinder's the one they lie least along; each normal's line passes
 * through the axis, which places it; and the distance from the axis grows evenly along it, which gives the radius and
 * the slope. A spline's normals follow its wall less nearly than its points do, so the wall found from them is then
 * moved to where the points lie nearest it ([nearest]).
 */
internal fun BSplineSurface.wallLainOn(within: Double, between: Double = within): Surface? {
    SplineRunsOnWork.fits++
    val at = stations(knotsU, spanU).flatMap { u -> stations(knotsV, spanV).map { v -> Vec2(u, v) } }
    val points = at.map(::point)
    val normals = at.map(::normal)
    val mean = normals.fold(Vec3.ZERO) { sum, n -> sum + n } * (1.0 / normals.size)
    val walls = listOfNotNull(
        leastSpread(normals)?.let { axis -> onAxis(axis, points, normals) }?.let { (frame, _, radii) ->
            nearest(Cone(frame, radii.average(), 0.0), points, CONE_MOVES.dropLast(1)).let { Cylinder(it.frame, it.radius) }
        }?.takeIf { it.radius > within },
        leastSpread(normals.map { it - mean })?.let { axis -> onAxis(axis, points, normals) }?.let { (frame, heights, radii) ->
            // A cone whose radius changes by less than that along the whole wall is the cylinder.
            evenGrowth(heights, radii)?.takeIf { (_, slope) -> abs(slope) * (heights.max() - heights.min()) > within }
                ?.let { (radius, slope) -> nearest(Cone(frame, radius, slope), points, CONE_MOVES) }
        },
    )
    val off = { wall: Surface -> points.maxOf { abs(wall.signedDistance(it)) } }
    val tolerance = Tolerance(between)
    return walls.firstOrNull { off(it) <= within && liesOn(it, tolerance) }
}

/**
 * The cone nearest this surface, weighed evenly over its parameters, or null where some of the surface is not proven to
 * lie within [within] of it. A patch drawn to a corner has no normals there to find the cone by: it is found from the
 * nearest cylinder instead, at ever closer points until the cone holds still.
 */
internal fun BSplineSurface.coneLainOn(within: Double): Cone? {
    val cones = generateSequence(1) { it * 2 }.map { parts ->
        val across = weighed(knotsV, spanV, parts)
        val stations = weighed(knotsU, spanU, parts).flatMap { (u, a) -> across.map { (v, b) -> Vec2(u, v) to a * b } }
        val points = stations.map { point(it.first) }
        val weights = stations.map { it.second }
        val normals = stations.map { normal(it.first) }
        leastSpread(normals)?.let { onAxis(it, points, normals) }?.let { (frame, _, radii) ->
            val round = nearest(Cone(frame, radii.average(), 0.0), points, CONE_MOVES.dropLast(1), weights)
            val cone = nearest(round, points, CONE_MOVES, weights, HALVED)
            // The nearest cone strays on the whole no further than any other: past [within], no cone lies that near.
            val strays = points.indices.sumOf { weights[it] * cone.signedDistance(points[it]).pow(2) } / weights.sum()
            (cone to points).takeIf { strays <= within * within }
        }
    }
    val settled = cones.takeWhile { it != null }.filterNotNull().zipWithNext().firstOrNull { (coarse, fine) ->
        fine.second.all { p -> abs(coarse.first.signedDistance(p) - fine.first.signedDistance(p)) <= Tolerance.DEFAULT.linear }
    }
    return settled?.second?.first?.takeIf { liesOn(it, Tolerance(within)) }
}

/** The nodes, with their weights, a sum over each of the [parts] of every span between two knots of [knots] within [span] is taken at. */
private fun weighed(knots: List<Double>, span: ClosedFloatingPointRange<Double>, parts: Int): List<Pair<Double, Double>> =
    knots.filter { it in span }.distinct().sorted().zipWithNext().flatMap { (from, to) ->
        val half = (to - from) / parts / 2
        (0 until parts).flatMap { part -> GAUSS.map { (node, weight) -> from + half * (2 * part + 1 + node) to half * weight } }
    }

/** A frame about the line along [axis] the lines through [points] along [normals] pass, each point's height along it and distance from it. */
private fun onAxis(axis: Vec3, points: List<Vec3>, normals: List<Vec3>): Triple<Frame, List<Double>, List<Double>>? {
    val through = whereLinesPass(points, normals, axis) ?: return null
    val heights = points.map { (it - through) dot axis }
    return Triple(Frame.fromZ(through, axis), heights, points.mapIndexed { i, p -> (p - through - axis * heights[i]).length })
}

/** How often a wall was looked for under a B-spline, for tests that count the work. */
internal object SplineRunsOnWork {
    var fits: Int = 0
}

/** The ends and the middle of each span between two knots of [knots] within [span]. */
private fun stations(knots: List<Double>, span: ClosedFloatingPointRange<Double>): List<Double> {
    val ends = knots.filter { it in span }.distinct().sorted()
    return (ends + ends.zipWithNext { a, b -> (a + b) / 2 }).sorted()
}

/**
 * The direction [d] spread least along: the axis of their second moments with the least. Of normals as they are it is
 * the direction they lie least along, a cylinder's axis; of normals less their mean, the one they vary least along, a
 * cone's. Null where they spread along no direction more than another.
 */
private fun leastSpread(d: List<Vec3>): Vec3? {
    val xx = d.sumOf { it.x * it.x }
    val yy = d.sumOf { it.y * it.y }
    val zz = d.sumOf { it.z * it.z }
    val xy = d.sumOf { it.x * it.y }
    val xz = d.sumOf { it.x * it.z }
    val yz = d.sumOf { it.y * it.z }
    // The eigenvalues of a symmetric matrix of three rows, in closed form.
    val third = (xx + yy + zz) / 3
    val offDiagonal = xy * xy + xz * xz + yz * yz
    val spread = sqrt(((xx - third) * (xx - third) + (yy - third) * (yy - third) + (zz - third) * (zz - third) + 2 * offDiagonal) / 6)
    if (spread <= 0.0) return null
    val (a, b, c) = Triple((xx - third) / spread, (yy - third) / spread, (zz - third) / spread)
    val (e, f, g) = Triple(xy / spread, xz / spread, yz / spread)
    val halfDeterminant = (a * (b * c - g * g) - e * (e * c - g * f) + f * (e * g - b * f)) / 2
    val angle = acos(halfDeterminant.coerceIn(-1.0, 1.0)) / 3
    val least = third + 2 * spread * cos(angle + 2 * PI / 3)
    // Its eigenvector is square to every row of the matrix less that value: the longest cross of two of them.
    val rows = listOf(Vec3(xx - least, xy, xz), Vec3(xy, yy - least, yz), Vec3(xz, yz, zz - least))
    val across = listOf(rows[0] cross rows[1], rows[1] cross rows[2], rows[2] cross rows[0]).maxBy { it.length }
    return across.takeIf { it.length > 0.0 }?.normalized()
}

/**
 * The point nearest the lines through [points] along [normals] that a line along [axis] passes through, taken where it
 * is square to [axis] from the points' middle. Null where the lines say nothing of it, all lying along one plane.
 */
private fun whereLinesPass(points: List<Vec3>, normals: List<Vec3>, axis: Vec3): Vec3? {
    val middle = points.fold(Vec3.ZERO) { sum, p -> sum + p } * (1.0 / points.size)
    // Each line and the axis lie in one plane where they meet: (c - p) . (n x axis) = 0, least squares over c, which
    // is held at the middle's height along the axis.
    val across = normals.map { it cross axis }
    var (xx, yy, zz) = Triple(axis.x * axis.x, axis.y * axis.y, axis.z * axis.z)
    var (xy, xz, yz) = Triple(axis.x * axis.y, axis.x * axis.z, axis.y * axis.z)
    var right = Vec3.ZERO
    across.forEachIndexed { i, m ->
        xx += m.x * m.x
        yy += m.y * m.y
        zz += m.z * m.z
        xy += m.x * m.y
        xz += m.x * m.z
        yz += m.y * m.z
        right += m * ((points[i] - middle) dot m)
    }
    val determinant = xx * (yy * zz - yz * yz) - xy * (xy * zz - yz * xz) + xz * (xy * yz - yy * xz)
    if (abs(determinant) <= 0.0) return null
    val solved = Vec3(
        right.x * (yy * zz - yz * yz) - xy * (right.y * zz - yz * right.z) + xz * (right.y * yz - yy * right.z),
        xx * (right.y * zz - yz * right.z) - right.x * (xy * zz - yz * xz) + xz * (xy * right.z - right.y * xz),
        xx * (yy * right.z - right.y * yz) - xy * (xy * right.z - right.y * xz) + right.x * (xy * yz - yy * xz),
    ) * (1.0 / determinant)
    return (middle + solved).takeIf { it.isFinite }
}

/** The radius at no height and its growth with height that [radii] at [heights] follow most nearly; null at one height. */
private fun evenGrowth(heights: List<Double>, radii: List<Double>): Pair<Double, Double>? {
    val h = heights.average()
    val r = radii.average()
    val spread = heights.sumOf { (it - h) * (it - h) }
    if (spread <= 0.0) return null
    val slope = heights.indices.sumOf { (heights[it] - h) * (radii[it] - r) } / spread
    return (r - slope * h) to slope
}

/**
 * [cone] moved to where the sum of the squares of [points]' distances from it is least, by the moves of [moving], with
 * Gauss–Newton steps for as long as each brings that sum down, each square counted by its
 * one of [weights], and each step the first of [shares] of it that does.
 */
private fun nearest(
    cone: Cone,
    points: List<Vec3>,
    moving: List<(Cone, Double) -> Cone>,
    weights: List<Double> = points.map { 1.0 },
    shares: Sequence<Double> = sequenceOf(1.0),
): Cone {
    val pulls = weights.map(::sqrt)
    fun moved(from: Cone, by: DoubleArray): Cone = moving.foldIndexed(from) { move, so, one -> one(so, by[move]) }
    fun offs(of: Cone): DoubleArray = DoubleArray(points.size) { of.signedDistance(points[it]) * pulls[it] }
    fun squares(of: DoubleArray): Double = of.sumOf { it * it }
    val moves = moving.indices
    var best = cone
    var least = squares(offs(best))
    while (true) {
        val here = offs(best)
        val step = sqrt(1.0.ulp)
        // How each point's distance changes with each move, by a small step of it.
        val columns = moves.map { move ->
            val there = offs(moving[move](best, step))
            DoubleArray(points.size) { (there[it] - here[it]) / step }
        }
        val system = moves.map { r -> DoubleArray(columns.size) { c -> points.indices.sumOf { columns[r][it] * columns[c][it] } } }
        val right = DoubleArray(columns.size) { r -> -points.indices.sumOf { columns[r][it] * here[it] } }
        val by = solved(system, right) ?: return best
        val (next, sum) = shares.map { share -> moved(best, by.map { it * share }.toDoubleArray()).let { it to squares(offs(it)) } }
            .firstOrNull { it.second < least } ?: return best
        best = next
        least = sum
    }
}

/** A step whole, then half of it and so on for as long as a share of it adds anything to one. */
private val HALVED: Sequence<Double> = generateSequence(1.0) { it / 2 }.takeWhile { 1.0 + it > 1.0 }

/** What a cone may move by: its axis turned two ways, shifted two ways across itself, its radius and, last, its slope. */
private val CONE_MOVES: List<(Cone, Double) -> Cone> = listOf(
    { cone, by -> cone.copy(frame = Frame.fromZ(cone.frame.origin, cone.frame.z + cone.frame.x * by, cone.frame.x)) },
    { cone, by -> cone.copy(frame = Frame.fromZ(cone.frame.origin, cone.frame.z + cone.frame.y * by, cone.frame.x)) },
    { cone, by -> cone.copy(frame = Frame(cone.frame.origin + cone.frame.x * by, cone.frame.x, cone.frame.y)) },
    { cone, by -> cone.copy(frame = Frame(cone.frame.origin + cone.frame.y * by, cone.frame.x, cone.frame.y)) },
    { cone, by -> cone.copy(radius = cone.radius + by) },
    { cone, by -> cone.copy(slope = cone.slope + by) },
)

/** The solution of [system] times it equal to [right], by elimination with the largest pivot; null where it has none. */
private fun solved(system: List<DoubleArray>, right: DoubleArray): DoubleArray? {
    val rows = system.mapIndexed { i, row -> row.copyOf(row.size + 1).also { it[row.size] = right[i] } }.toMutableList()
    val n = right.size
    for (column in 0 until n) {
        val pivot = (column until n).maxBy { abs(rows[it][column]) }
        if (abs(rows[pivot][column]) <= 0.0) return null
        rows[column] = rows[pivot].also { rows[pivot] = rows[column] }
        for (below in column + 1 until n) {
            val factor = rows[below][column] / rows[column][column]
            for (k in column..n) rows[below][k] -= factor * rows[column][k]
        }
    }
    val found = DoubleArray(n)
    for (row in n - 1 downTo 0) {
        found[row] = (rows[row][n] - (row + 1 until n).sumOf { rows[row][it] * found[it] }) / rows[row][row]
    }
    return found.takeIf { values -> values.all(Double::isFinite) }
}
