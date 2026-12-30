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
    if (one == null || other == null) return null
    val from = beside.first
    val to = beside.second
    if (from == null || to == null) return null
    val scratch = bothSheetsScratch.get()
    scratch.load(one, other, near, direction)
    return scratch.settle(from, to, steps, settled)
}

private val bothSheetsScratch = perThread { BothSheetsScratch() }

/** Reusable thread-local buffers for [Meeting.overBoth], avoiding per-step array, list, and range allocations. */
private class BothSheetsScratch {
    private val framedA = DoubleArray(Framed.SIZE)
    private val framedB = DoubleArray(Framed.SIZE)
    private val at = DoubleArray(AXES + 1)
    private val step = DoubleArray(AXES + 1)
    private val system = DoubleArray((AXES + 1) * (AXES + 1))

    private lateinit var one: BSplineSurface
    private lateinit var other: BSplineSurface
    private var near = Vec3.ZERO
    private var direction = Vec3.ZERO

    fun load(one: BSplineSurface, other: BSplineSurface, near: Vec3, direction: Vec3) {
        this.one = one
        this.other = other
        this.near = near
        this.direction = direction
    }

    fun settle(from: Vec2, to: Vec2, steps: Int, settled: Double): OnSheets? {
        at[0] = from.x
        at[1] = from.y
        at[2] = to.x
        at[AXES] = to.y
        var left = steps
        while (left-- > 0) {
            one.framed(at[0], at[1], framedA, keep = true)
            other.framed(at[2], at[AXES], framedB, keep = true)
            fill()
            val moved = if (solved(system, step)) {
                maxOf(movedBy(framedA, step[0], step[1]), movedBy(framedB, step[2], step[AXES]))
            } else {
                Double.NaN
            }
            if (!moved.isFinite() || !steppedWithin(one, 0) || !steppedWithin(other, 2)) return null
            if (moved <= settled * (1.0 + largest(framedA))) return found(settled)
        }
        return null
    }

    /** The system of the step: the two points made one, a coordinate a row, and the first kept in the plane, the last row. */
    private fun fill() {
        val size = step.size
        for (axis in 0 until AXES) {
            val row = axis * size
            system[row] = framedA[Framed.ALONG_U + axis]
            system[row + 1] = framedA[Framed.ALONG_V + axis]
            system[row + 2] = -framedB[Framed.ALONG_U + axis]
            system[row + AXES] = -framedB[Framed.ALONG_V + axis]
            step[axis] = framedA[Framed.POINT + axis] - framedB[Framed.POINT + axis]
        }
        val lastRow = AXES * size
        system[lastRow] = framedA.along(Framed.ALONG_U, direction)
        system[lastRow + 1] = framedA.along(Framed.ALONG_V, direction)
        system[lastRow + 2] = 0.0
        system[lastRow + AXES] = 0.0
        step[AXES] = (framedA[Framed.POINT] - near.x) * direction.x +
            (framedA[Framed.POINT + 1] - near.y) * direction.y +
            (framedA[Framed.POINT + 2] - near.z) * direction.z
    }

    /** The point settled on, where the two surfaces' points there lie within [settled] of each other's coordinates. */
    private fun found(settled: Double): OnSheets? {
        val onOne = Vec2(at[0], at[1])
        val onOther = Vec2(at[2], at[AXES])
        val p = one.point(onOne)
        val within = settled * (1.0 + p.largestComponent)
        return OnSheets(p, onOne, onOther).takeIf { p.distanceTo(other.point(onOther)) <= within }?.also {
            // The point's parameters are these: its normals, asked for next, are not searched for.
            one.knownAt(p, onOne)
            other.knownAt(p, onOther)
        }
    }

    /**
     * Whether [sheet]'s parameters at [offset], less the step's, stay within its own, taken round where it repeats:
     * written back where they do. On a border is past it, unless the parameter closes round.
     */
    private fun steppedWithin(sheet: BSplineSurface, offset: Int): Boolean {
        val u = onward(at[offset] - step[offset], sheet.spanU, sheet.periodU)
        val v = onward(at[offset + 1] - step[offset + 1], sheet.spanV, sheet.periodV)
        if (u == null || v == null) return false
        at[offset] = u
        at[offset + 1] = v
        return true
    }

    /** [t] taken round into [span] where it repeats with [period]; null where it lies past the span. */
    private fun onward(t: Double, span: ClosedFloatingPointRange<Double>, period: Double?): Double? = if (period != null) {
        wrapped(t, span.start, period)
    } else {
        t.takeIf { it > span.start && it < span.endInclusive }
    }

    /** How far a step of [du] and [dv] over a surface's parameters moves its point, by its derivatives in [framed]. */
    private fun movedBy(framed: DoubleArray, du: Double, dv: Double): Double {
        val dx = framed[Framed.ALONG_U] * du + framed[Framed.ALONG_V] * dv
        val dy = framed[Framed.ALONG_U + 1] * du + framed[Framed.ALONG_V + 1] * dv
        val dz = framed[Framed.ALONG_U + 2] * du + framed[Framed.ALONG_V + 2] * dv
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** The largest coordinate in size of the point [framed] holds. */
    private fun largest(framed: DoubleArray): Double =
        maxOf(abs(framed[Framed.POINT]), maxOf(abs(framed[Framed.POINT + 1]), abs(framed[Framed.POINT + 2])))

    /** The vector [this] holds from [from] on, dotted with [v]. */
    private fun DoubleArray.along(from: Int, v: Vec3): Double = this[from] * v.x + this[from + 1] * v.y + this[from + 2] * v.z
}

/**
 * Solves the square [system], row by row, for the right-hand side [values], into [values]: Gaussian elimination with the
 * largest pivot of each column. False where a pivot is no number or none, as where the two surfaces lie along each other.
 */
internal fun solved(system: DoubleArray, values: DoubleArray): Boolean {
    val size = values.size
    for (column in 0 until size) {
        var pivot = column
        var best = abs(system[column * size + column])
        for (row in column + 1 until size) {
            val v = abs(system[row * size + column])
            if (v > best) {
                best = v
                pivot = row
            }
        }
        val lead = system[pivot * size + column]
        if (lead == 0.0 || !lead.isFinite()) return false
        swapRows(system, values, column, pivot)
        val colRow = column * size
        for (row in column + 1 until size) {
            val r = row * size
            val factor = system[r + column] / lead
            for (k in column until size) system[r + k] -= factor * system[colRow + k]
            values[row] -= factor * values[column]
        }
    }
    for (row in size - 1 downTo 0) {
        val r = row * size
        var sum = values[row]
        for (k in row + 1 until size) sum -= system[r + k] * values[k]
        val solvedValue = sum / system[r + row]
        if (!solvedValue.isFinite()) return false
        values[row] = solvedValue
    }
    return true
}

/** Swaps rows [one] and [other] of [system] and of [values]. */
private fun swapRows(system: DoubleArray, values: DoubleArray, one: Int, other: Int) {
    if (one == other) return
    val size = values.size
    val r1 = one * size
    val r2 = other * size
    for (k in 0 until size) {
        val tmp = system[r1 + k]
        system[r1 + k] = system[r2 + k]
        system[r2 + k] = tmp
    }
    val tmp = values[one]
    values[one] = values[other]
    values[other] = tmp
}

private const val AXES = TraceNumbers.AXES
