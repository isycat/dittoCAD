package dittocad.kernel.geometry

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * This surface run on [reach] past its borders by the motion its net repeats by, along each way it does: a thread's
 * flank a file sweeps along a helix, its rows of points each the last turned about the axis and lifted along it, runs
 * on round the helix; a wall swept straight runs on straight and one revolved runs on round. Where it ends, a file's
 * surface is clamped, and its last [degree][BSplineSurface.degreeU] pieces bend in to end on its last row: the surface
 * run on leaves those out and carries on from the rows before them, so it is the file's surface over all but those
 * pieces at each end. Null where its net repeats by no one motion either way.
 */
fun BSplineSurface.screwedOnPast(reach: Double, tolerance: Tolerance): BSplineSurface? {
    val alongU = screwedOnU(reach, tolerance)
    val alongV = (alongU ?: this).transposed().screwedOnU(reach, tolerance)?.transposed()
    return alongV ?: alongU
}

/**
 * This surface run on round the axis it is turned about, by its own arc again past each end of it: a torus or a cone a
 * file writes as one rational arc stays that torus or cone. Null where it is no such arc along u or v.
 */
fun BSplineSurface.turnedOnPast(tolerance: Tolerance): BSplineSurface? =
    turnedOnU(tolerance) ?: transposed().turnedOnU(tolerance)?.transposed()

private fun BSplineSurface.turnedOnU(tolerance: Tolerance): BSplineSurface? {
    val motion = turnAlongU(tolerance) ?: return null
    val (after, before) = listOf(motion, motion.inverse()).map { by -> copy(net = net.map { row -> row.map(by::point) }) }
    val run = before.followedBy(this, tolerance)?.followedBy(after, tolerance) ?: return null
    val (start, end) = knotsU.first() to knotsU.last()
    val laid = run.copy(knotsU = run.knotsU.map { it - run.knotsU.first() + 2 * start - end })
    return laid.takeIf { listOf(start, end).all { at -> it.smoothAcross(at, tolerance) } }
}

/** The turn that takes the first row of this surface's net to its last, where the surface is one arc of that turn along u. */
private fun BSplineSurface.turnAlongU(tolerance: Tolerance): Transform? {
    val shares = weights?.takeIf { degreeU == 2 && net.size == degreeU + 1 && net.first().size > 2 } ?: return null
    val (first, last) = net.first() to net.last()
    val middle = first.size / 2
    val frames = listOf(first, last).mapNotNull { frameOf(it.first(), it.last(), it[middle]) }
    val motion = if (frames.size == 2) motionOf(frames.first(), frames.last(), first.first(), last.first()) else return null
    // The middle weight of a circle's arc is the cosine of half its turn, which the motion's trace gives.
    val half = sqrt(maxOf(0.0, motion.row0.x + motion.row1.y + motion.row2.z + 1.0)) / 2
    val arcs = first.indices.all { j ->
        val (start, mid, end) = shares.map { it[j] }
        abs(end - start) <= EVEN * start && abs(mid - half * start) <= EVEN * start &&
            motion.point(first[j]).distanceTo(last[j]) <= tolerance.linear
    }
    return motion.takeIf { arcs && half < 1.0 - EVEN }
}

/**
 * This surface run on past both ends of u by the motion that takes each regular row of its net to the next, or null
 * where there is none: the rows each piece of the surface is made of alike, its knots along u evenly spaced, the
 * surface not rational.
 */
private fun BSplineSurface.screwedOnU(reach: Double, tolerance: Tolerance): BSplineSurface? {
    val degree = degreeU
    // Rows whose functions are all whole, uneven knots at the clamped ends playing no part in them.
    val first = degree
    val last = net.size - degree - 1
    val step = knotsU[degree + 1] - knotsU[degree]
    var even = step > 0.0
    val knotEnd = knotsU.size - degree
    for (i in degree until knotEnd - 1) {
        if (!even) break
        if (abs(knotsU[i + 1] - knotsU[i] - step) > EVEN * step) even = false
    }
    val plain = weights == null && reach > 0.0
    val motion = if (plain && even && last - first >= MOTION_ROWS) motionOf(net[first], net[first + 1], net[first + 2]) else null
    val repeats = motion != null &&
        (first until last).all { i -> net[i].indices.all { j -> motion.point(net[i][j]).distanceTo(net[i + 1][j]) <= tolerance.linear } }
    val stride = if (repeats) net[first].indices.maxOf { net[first][it].distanceTo(net[first + 1][it]) } else 0.0
    if (motion == null || stride <= tolerance.linear) return null
    val more = rowsFor(motion, reach, stride)
    val back = motion.inverse()
    val extra = more + degree
    val before = ArrayList<List<Vec3>>(extra)
    var prevRow = net[first]
    repeat(extra) {
        prevRow = prevRow.map(back::point)
        before.add(prevRow)
    }
    before.reverse()
    val after = ArrayList<List<Vec3>>(extra)
    var nextRow = net[last]
    repeat(extra) {
        nextRow = nextRow.map(motion::point)
        after.add(nextRow)
    }
    val rows = before + net.subList(first, last + 1) + after
    // Evenly spaced knots, each row's where it was: a point of the file's surface keeps its parameters.
    val start = knotsU[degree] - (more + degree) * step
    val knots = (0..rows.size + degree).map { start + it * step }
    return BSplineSurface(degree, degreeV, knots, knotsV, rows, null).clamped()
}

/**
 * How many rows past each end a surface whose rows repeat by [motion], [stride] apart at most, runs on by to reach
 * [reach] past its border: along a helix, as far as the motion lifts along its axis, every row only that far on however
 * far round it goes (a thread's flank, a twelfth of a turn and a twelfth of its pitch each row); straight on or round,
 * as far as the rows lie apart.
 */
private fun rowsFor(motion: Transform, reach: Double, stride: Double): Int {
    // Twice the sine of the turn times its axis, from the turn's matrix.
    val twice = Vec3(motion.row2.y - motion.row1.z, motion.row0.z - motion.row2.x, motion.row1.x - motion.row0.y)
    val lift = if (twice.length > 0.0) abs(motion.translation dot twice.normalized()) else 0.0
    val by = if (lift > stride * LEAD_LEAST) lift else stride
    return ceil(reach / by).toInt().coerceIn(1, MOST_ROWS)
}

/**
 * The rigid motion that takes [a] to [b] and [b] to [c], rows of points alike: worked out from three points of the two
 * rows, two ends of [a] and the first of [b], and so exact where the rows repeat by one; null where those lie in a line.
 */
private fun motionOf(a: List<Vec3>, b: List<Vec3>, c: List<Vec3>): Transform? {
    val from = frameOf(a.first(), a.last(), b.first()) ?: return null
    val to = frameOf(b.first(), b.last(), c.first()) ?: return null
    return motionOf(from, to, a.first(), b.first())
}

/** The rigid motion that takes the frame [from] at [start] to the frame [to] at [end], each axis to the same axis. */
private fun motionOf(from: Triple<Vec3, Vec3, Vec3>, to: Triple<Vec3, Vec3, Vec3>, start: Vec3, end: Vec3): Transform {
    val f0 = from.first
    val f1 = from.second
    val f2 = from.third
    val t0 = to.first
    val t1 = to.second
    val t2 = to.third
    val row0 = Vec3(
        t0.x * f0.x + t1.x * f1.x + t2.x * f2.x,
        t0.x * f0.y + t1.x * f1.y + t2.x * f2.y,
        t0.x * f0.z + t1.x * f1.z + t2.x * f2.z,
    )
    val row1 = Vec3(
        t0.y * f0.x + t1.y * f1.x + t2.y * f2.x,
        t0.y * f0.y + t1.y * f1.y + t2.y * f2.y,
        t0.y * f0.z + t1.y * f1.z + t2.y * f2.z,
    )
    val row2 = Vec3(
        t0.z * f0.x + t1.z * f1.x + t2.z * f2.x,
        t0.z * f0.y + t1.z * f1.y + t2.z * f2.y,
        t0.z * f0.z + t1.z * f1.z + t2.z * f2.z,
    )
    val rotation = Transform(row0, row1, row2, Vec3.ZERO)
    return rotation.copy(translation = end - rotation.direction(start))
}

/** Three unit axes at right angles: along [p] to [q], then towards [r] square to that, then square to both; null in a line. */
private fun frameOf(p: Vec3, q: Vec3, r: Vec3): Triple<Vec3, Vec3, Vec3>? {
    val along = q - p
    if (along.length == 0.0) return null
    val x = along.normalized()
    val toward = (r - p) - x * ((r - p) dot x)
    if (toward.length <= LINE * along.length) return null
    val y = toward.normalized()
    return Triple(x, y, x cross y)
}

/** Rows past the clamped ends a motion is worked out from and checked on, at least. */
private const val MOTION_ROWS = 3

/** Rows a surface runs on by past each end, at most. */
private const val MOST_ROWS = 256

/** How far a row is lifted along the turn's axis, as a share of how far it moves, for the rows to wind round a helix. */
private const val LEAD_LEAST = 1e-3

/** How unevenly, as a share of their spacing, knots may lie and still be even. */
private const val EVEN = 1e-9

/** How near a line, as a share of their spread, three points lie to fix no frame. */
private const val LINE = 1e-9
