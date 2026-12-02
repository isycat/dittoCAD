package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The curve's point in the plane through [near] square to [direction], where both surfaces met are B-splines whose
 * parameters at [beside], a point of the curve near it, are known: Newton's steps over both surfaces' parameters at
 * once, the two points made one and kept in the plane, each step one evaluation of each surface, at most [steps] of them,
 * until one moves either point no more than [settled] of its coordinates. A step in space that searched each surface for
 * its nearest point, steps within steps, was most of the work of a Boolean of two splines (a key ring cut by a copy of
 * itself). Null where either is no B-spline or its parameters are not known, a step leaves either's parameters, or none
 * settles: past a border a surface is its slope carried on, which its parameters do not draw.
 */
internal fun Meeting.overBoth(near: Vec3, direction: Vec3, beside: OnSheets, steps: Int, settled: Double): OnSheets? {
    val one = first as? BSplineSurface
    val other = second as? BSplineSurface
    val sheets = if (one != null && other != null) BothSheets(one, other, near, direction) else null
    val from = beside.first
    val to = beside.second
    return if (sheets == null || from == null || to == null) null else sheets.settle(from, to, steps, settled)
}

/** Newton's steps over the parameters of [one] and [other] at once, towards their curve's point in the plane through [near] square to [direction]. */
private class BothSheets(val one: BSplineSurface, val other: BSplineSurface, val near: Vec3, val direction: Vec3) {
    private val sheets = listOf(one, other)

    /** Each surface's point and derivatives at its parameters, as [BSplineSurface.framed] writes them. */
    private val framed = sheets.map { DoubleArray(Framed.SIZE) }

    /** The parameters, two on each surface, one surface after the other. */
    private val at = DoubleArray(sheets.size * 2)

    /** Its equations, one a coordinate and the plane's, and as many unknowns: the step, solved for in place. */
    private val step = DoubleArray(at.size)
    private val system = DoubleArray(step.size * step.size)

    fun settle(from: Vec2, to: Vec2, steps: Int, settled: Double): OnSheets? {
        listOf(from, to).forEachIndexed { k, uv ->
            at[k * 2] = uv.x
            at[k * 2 + 1] = uv.y
        }
        var left = steps
        while (left-- > 0) {
            sheets.forEachIndexed { k, sheet -> sheet.framed(at[k * 2], at[k * 2 + 1], framed[k], keep = true) }
            fill()
            val moved = if (solved(system, step)) {
                sheets.indices.maxOf {
                    movedBy(framed[it], step[it * 2], step[it * 2 + 1])
                }
            } else {
                Double.NaN
            }
            if (!moved.isFinite() || sheets.indices.any { !steppedWithin(it) }) return null
            if (moved <= settled * (1.0 + largest(framed.first()))) return found(settled)
        }
        return null
    }

    /** The system of the step: the two points made one, a coordinate a row, and the first kept in the plane, the last row. */
    private fun fill() {
        val size = step.size
        val (a, b) = framed
        for (axis in 0 until AXES) {
            framed.forEachIndexed { k, sheet ->
                val sign = if (k == 0) 1.0 else -1.0
                system[axis * size + k * 2] = sign * sheet[Framed.ALONG_U + axis]
                system[axis * size + k * 2 + 1] = sign * sheet[Framed.ALONG_V + axis]
            }
            step[axis] = a[Framed.POINT + axis] - b[Framed.POINT + axis]
        }
        for (k in 0 until size) {
            system[AXES * size + k] =
                if (k < 2) a.along(if (k == 0) Framed.ALONG_U else Framed.ALONG_V, direction) else 0.0
        }
        step[AXES] = (0 until AXES).sumOf { axis -> (a[Framed.POINT + axis] - near.coordinate(axis)) * direction.coordinate(axis) }
    }

    /** The point settled on, where the two surfaces' points there lie within [settled] of each other's coordinates. */
    private fun found(settled: Double): OnSheets? {
        val (onOne, onOther) = Vec2(at[0], at[1]) to Vec2(at[2], at[at.size - 1])
        val p = one.point(onOne)
        val within = settled * (1.0 + p.largestComponent)
        return OnSheets(p, onOne, onOther).takeIf { p.distanceTo(other.point(onOther)) <= within }?.also {
            // The point's parameters are these: its normals, asked for next, are not searched for.
            one.parametersNear(p, onOne, within)
            other.parametersNear(p, onOther, within)
        }
    }

    /**
     * Whether the [k]-th surface's parameters, less the step's, stay within its own, taken round where it repeats:
     * written back where they do. On a border is past it, unless the parameter closes round.
     */
    private fun steppedWithin(k: Int): Boolean {
        val sheet = sheets[k]
        val u = onward(at[k * 2] - step[k * 2], sheet.spanU, sheet.periodU)
        val v = onward(at[k * 2 + 1] - step[k * 2 + 1], sheet.spanV, sheet.periodV)
        if (u == null || v == null) return false
        at[k * 2] = u
        at[k * 2 + 1] = v
        return true
    }

    /** [t] taken round into [span] where it repeats with [period]; null where it lies past the span. */
    private fun onward(t: Double, span: ClosedFloatingPointRange<Double>, period: Double?): Double? = if (period != null) {
        wrapped(t, span.start, period)
    } else {
        t.takeIf { it > span.start && it < span.endInclusive }
    }

    /** How far a step of [du] and [dv] over a surface's parameters moves its point, by its derivatives in [framed]. */
    private fun movedBy(framed: DoubleArray, du: Double, dv: Double): Double = sqrt(
        (0 until AXES).sumOf { axis ->
            val moved = framed[Framed.ALONG_U + axis] * du + framed[Framed.ALONG_V + axis] * dv
            moved * moved
        },
    )

    /** The largest coordinate in size of the point [framed] holds. */
    private fun largest(framed: DoubleArray): Double = (0 until AXES).maxOf { abs(framed[Framed.POINT + it]) }

    /** The vector [this] holds from [from] on, dotted with [v]. */
    private fun DoubleArray.along(from: Int, v: Vec3): Double = (0 until AXES).sumOf { this[from + it] * v.coordinate(it) }

    private fun Vec3.coordinate(axis: Int): Double = when (axis) {
        0 -> x
        1 -> y
        else -> z
    }
}

/**
 * Solves the square [system], row by row, for the right-hand side [values], into [values]: Gaussian elimination with the
 * largest pivot of each column. False where a pivot is no number or none, as where the two surfaces lie along each other.
 */
internal fun solved(system: DoubleArray, values: DoubleArray): Boolean {
    val size = values.size
    for (column in 0 until size) {
        val pivot = (column until size).maxBy { abs(system[it * size + column]) }
        val lead = system[pivot * size + column]
        if (lead == 0.0 || !lead.isFinite()) return false
        swapRows(system, values, column, pivot)
        for (row in column + 1 until size) {
            val factor = system[row * size + column] / lead
            for (k in column until size) system[row * size + k] -= factor * system[column * size + k]
            values[row] -= factor * values[column]
        }
    }
    for (row in size - 1 downTo 0) {
        val sum = (row + 1 until size).fold(values[row]) { left, k -> left - system[row * size + k] * values[k] }
        values[row] = sum / system[row * size + row]
    }
    return values.all { it.isFinite() }
}

/** Swaps rows [one] and [other] of [system] and of [values]. */
private fun swapRows(system: DoubleArray, values: DoubleArray, one: Int, other: Int) {
    if (one == other) return
    val size = values.size
    for (k in 0 until size) system[one * size + k] = system[other * size + k].also { system[other * size + k] = system[one * size + k] }
    values[one] = values[other].also { values[other] = values[one] }
}

private const val AXES = TraceNumbers.AXES
