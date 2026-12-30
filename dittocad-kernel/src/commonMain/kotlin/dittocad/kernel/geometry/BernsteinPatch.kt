package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A polynomial over a span's unit square in Bernstein form, of degrees [p] in u and [q] in v, each coefficient [parts]
 * numbers (a point's three or a weight's one), row by row along u: sums and derivatives of such are such again,
 * exactly but for rounding, and the polynomial lies within the hull of its coefficients over the square.
 */
internal class BernsteinPatch(val p: Int, val q: Int, val parts: Int, val c: DoubleArray) {
    /**
     * This polynomial of a point's three parts less [shift] times [weight], a polynomial of one part: both raised to
     * the higher of their degrees, the weight's not at all where it has none, as one weight's.
     */
    fun less(shift: Vec3, weight: BernsteinPatch): BernsteinPatch {
        val constant = weight.p == 0 && weight.q == 0
        // Less nothing it is itself: a weight's derivative where the weight is one throughout, as most surfaces' are.
        if (constant && weight.c[0] == 0.0) return this
        val own = if (constant) this else elevated(max(p, weight.p), max(q, weight.q))
        val w = if (constant) weight else weight.elevated(own.p, own.q)
        val src = own.c
        val wc = w.c
        val out = DoubleArray(src.size)
        val axes = TraceNumbers.AXES
        val sx = shift.x
        val sy = shift.y
        val sz = shift.z
        val count = src.size / axes
        var at = 0
        if (constant) {
            val w0 = wc[0]
            val dx = sx * w0
            val dy = sy * w0
            val dz = sz * w0
            for (k in 0 until count) {
                out[at] = src[at] - dx
                out[at + 1] = src[at + 1] - dy
                out[at + 2] = src[at + 2] - dz
                at += axes
            }
        } else {
            for (k in 0 until count) {
                val wk = wc[k]
                out[at] = src[at] - sx * wk
                out[at + 1] = src[at + 1] - sy * wk
                out[at + 2] = src[at + 2] - sz * wk
                at += axes
            }
        }
        return BernsteinPatch(own.p, own.q, parts, out)
    }

    /** Its derivative along u ([alongU]) or v, over a span [width] wide that way: its coefficients' differences, times its degree. */
    fun derivative(alongU: Boolean, width: Double): BernsteinPatch {
        val degree = if (alongU) p else q
        if (degree == 0) return BernsteinPatch(p, q, parts, DoubleArray(c.size))
        val pp = if (alongU) p - 1 else p
        val qq = if (alongU) q else q - 1
        val step = if (alongU) (q + 1) * parts else parts
        val scale = degree / width
        val out = DoubleArray((pp + 1) * (qq + 1) * parts)
        for (i in 0..pp) derivativeRow(i, qq, step, scale, out)
        return BernsteinPatch(pp, qq, parts, out)
    }

    private fun derivativeRow(i: Int, qq: Int, step: Int, scale: Double, out: DoubleArray) {
        var to = i * (qq + 1) * parts
        var from = i * (q + 1) * parts
        when (parts) {
            1 -> for (j in 0..qq) {
                out[to++] = (c[from + step] - c[from]) * scale
                from++
            }
            TraceNumbers.AXES -> for (j in 0..qq) {
                out[to] = (c[from + step] - c[from]) * scale
                out[to + 1] = (c[from + 1 + step] - c[from + 1]) * scale
                out[to + 2] = (c[from + 2 + step] - c[from + 2]) * scale
                to += TraceNumbers.AXES
                from += TraceNumbers.AXES
            }
            else -> for (j in 0..qq) {
                for (m in 0 until parts) out[to + m] = (c[from + m + step] - c[from + m]) * scale
                to += parts
                from += parts
            }
        }
    }

    /** The same polynomial in degrees [toP] and [toQ], no less than its own: each degree raised one at a time. */
    fun elevated(toP: Int, toQ: Int): BernsteinPatch {
        var raised = this
        while (raised.p < toP) raised = raised.raisedOnce(true)
        while (raised.q < toQ) raised = raised.raisedOnce(false)
        return raised
    }

    private fun raisedOnce(alongU: Boolean): BernsteinPatch {
        val pp = if (alongU) p + 1 else p
        val qq = if (alongU) q else q + 1
        val degree = if (alongU) pp else qq
        val out = DoubleArray((pp + 1) * (qq + 1) * parts)
        // Each coefficient r of the raised is r / n of the one before it and the rest of the one at r, n its degree.
        val before = if (alongU) (q + 1) * parts else parts
        val oldRow = (q + 1) * parts
        val newRow = (qq + 1) * parts
        for (i in 0..pp) {
            val dstRow = i * newRow
            val srcRow = i * oldRow
            for (j in 0..qq) {
                val r = if (alongU) i else j
                raiseCell(out, dstRow + j * parts, srcRow + j * parts, before, r.toDouble() / degree)
            }
        }
        return BernsteinPatch(pp, qq, parts, out)
    }

    private fun raiseCell(out: DoubleArray, dst: Int, here: Int, before: Int, share: Double) {
        val rest = 1.0 - share
        for (m in 0 until parts) {
            out[dst + m] = (if (share == 0.0) 0.0 else share * c[here + m - before]) + (if (share == 1.0) 0.0 else rest * c[here + m])
        }
    }

    /** The most its coefficients come to: as lengths, or along [along], a unit direction, where it is a point's; as sizes, a weight's. */
    fun most(along: Vec3? = null): Double {
        var most = 0.0
        if (parts == 1) {
            for (k in c.indices) most = max(most, abs(c[k]))
            return most
        }
        val axes = TraceNumbers.AXES
        var at = 0
        if (along == null) {
            while (at < c.size) {
                val x = c[at]
                val y = c[at + 1]
                val z = c[at + 2]
                most = max(most, sqrt(x * x + y * y + z * z))
                at += axes
            }
        } else {
            val ax = along.x
            val ay = along.y
            val az = along.z
            while (at < c.size) {
                most = max(most, abs(c[at] * ax + c[at + 1] * ay + c[at + 2] * az))
                at += axes
            }
        }
        return most
    }

    /**
     * The most [less] would give, of [shift] and a weight of one part and no degree, [weight], come to ([most]): the
     * same numbers worked as they are read, never made.
     */
    fun mostLess(shift: Vec3, weight: Double, along: Vec3? = null): Double {
        var most = 0.0
        val axes = TraceNumbers.AXES
        val dx = shift.x * weight
        val dy = shift.y * weight
        val dz = shift.z * weight
        var at = 0
        if (along == null) {
            while (at < c.size) {
                val x = c[at] - dx
                val y = c[at + 1] - dy
                val z = c[at + 2] - dz
                most = max(most, sqrt(x * x + y * y + z * z))
                at += axes
            }
        } else {
            val ax = along.x
            val ay = along.y
            val az = along.z
            while (at < c.size) {
                val x = c[at] - dx
                val y = c[at + 1] - dy
                val z = c[at + 2] - dz
                most = max(most, abs(x * ax + y * ay + z * az))
                at += axes
            }
        }
        return most
    }

    /**
     * The sum over its parts and [other]'s, part by part, of their products: a dot product, a polynomial of one part,
     * the products added into one array as each is worked, never each made alone and added after.
     */
    fun dot(other: BernsteinPatch): BernsteinPatch {
        val out = DoubleArray((p + other.p + 1) * (q + other.q + 1))
        for (k in 0 until parts) addScaled(k, other, k, 1.0, out)
        unscaled(out, p + other.p, q + other.q)
        return BernsteinPatch(p + other.p, q + other.q, 1, out)
    }

    /** [dot]'s coefficients worked into the first of [out], as many as it has, which it gives: no array made. */
    fun dotInto(other: BernsteinPatch, out: DoubleArray): Int {
        val size = (p + other.p + 1) * (q + other.q + 1)
        out.fill(0.0, 0, size)
        if (parts == TraceNumbers.AXES && other.parts == TraceNumbers.AXES) {
            addDot3(other, out)
        } else {
            for (k in 0 until parts) addScaled(k, other, k, 1.0, out)
        }
        unscaled(out, p + other.p, q + other.q)
        return size
    }

    /**
     * [dotInto] with a polynomial whose parts are [others]' one each, all of the same degrees: the parts never put
     * together into one polynomial made for it.
     */
    fun dotInto(others: List<BernsteinPatch>, out: DoubleArray): Int {
        val (op, oq) = others[0].p to others[0].q
        val size = (p + op + 1) * (q + oq + 1)
        out.fill(0.0, 0, size)
        if (parts == TraceNumbers.AXES && isThreeScalars(others)) {
            addDotParts3(others, out)
        } else {
            for (k in 0 until parts) addScaled(k, others[k], 0, 1.0, out)
        }
        unscaled(out, p + op, q + oq)
        return size
    }

    /** Its part [a] times [other]'s part [b], less its part [b] times [other]'s part [a]: a part of a cross product. */
    fun crossPart(a: Int, other: BernsteinPatch, b: Int): BernsteinPatch {
        val out = DoubleArray((p + other.p + 1) * (q + other.q + 1))
        addScaled(a, other, b, 1.0, out)
        addScaled(b, other, a, -1.0, out)
        unscaled(out, p + other.p, q + other.q)
        return BernsteinPatch(p + other.p, q + other.q, 1, out)
    }

    private fun isThreeScalars(others: List<BernsteinPatch>): Boolean =
        others.size == TraceNumbers.AXES && others[0].parts == 1 && others[1].parts == 1 && others[2].parts == 1

    private fun addDot3(other: BernsteinPatch, out: DoubleArray) {
        val axes = TraceNumbers.AXES
        val qq1 = q + other.q + 1
        val mineU = binomials(p)
        val otherU = binomials(other.p)
        val mineV = binomials(q)
        val otherV = binomials(other.q)
        val myRow = (q + 1) * axes
        val otherRow = (other.q + 1) * axes
        val otherC = other.c
        val strideA = other.p + 1
        for (ia in 0 until (p + 1) * strideA) {
            val i = ia / strideA
            val a = ia % strideA
            val alongU = mineU[i] * otherU[a]
            val myBase = i * myRow
            val otherBase = a * otherRow
            val rowBase = (i + a) * qq1
            for (j in 0..q) {
                val mScale = alongU * mineV[j]
                val mj = myBase + j * axes
                val mx = c[mj] * mScale
                val my = c[mj + 1] * mScale
                val mz = c[mj + 2] * mScale
                val row = rowBase + j
                for (b in 0..other.q) {
                    val ov = otherV[b]
                    val ob = otherBase + b * axes
                    out[row + b] += mx * ov * otherC[ob] + my * ov * otherC[ob + 1] + mz * ov * otherC[ob + 2]
                }
            }
        }
    }

    private fun addDotParts3(others: List<BernsteinPatch>, out: DoubleArray) {
        val axes = TraceNumbers.AXES
        val op = others[0].p
        val oq = others[0].q
        val qq1 = q + oq + 1
        val mineU = binomials(p)
        val otherU = binomials(op)
        val mineV = binomials(q)
        val otherV = binomials(oq)
        val myRow = (q + 1) * axes
        val otherRow = oq + 1
        val cx = others[0].c
        val cy = others[1].c
        val cz = others[2].c
        val strideA = op + 1
        for (ia in 0 until (p + 1) * strideA) {
            val i = ia / strideA
            val a = ia % strideA
            val alongU = mineU[i] * otherU[a]
            val myBase = i * myRow
            val otherBase = a * otherRow
            val rowBase = (i + a) * qq1
            for (j in 0..q) {
                val mScale = alongU * mineV[j]
                val mj = myBase + j * axes
                val mx = c[mj] * mScale
                val my = c[mj + 1] * mScale
                val mz = c[mj + 2] * mScale
                val row = rowBase + j
                for (b in 0..oq) {
                    val ov = otherV[b]
                    val ob = otherBase + b
                    out[row + b] += mx * ov * cx[ob] + my * ov * cy[ob] + mz * ov * cz[ob]
                }
            }
        }
    }

    /**
     * Adds [scale] times the product of its part [k] and [other]'s part [l] into [out], each coefficient times the share
     * its place in the product has, n choose r along u times m choose s along v, which [unscaled] then takes out once.
     * Every product added into one array has its degrees, so each coefficient's share is taken out once, not divided
     * out of each pair added: the divisions were most of a B-spline piece's bend (cup's cone face moved out).
     */
    private fun addScaled(k: Int, other: BernsteinPatch, l: Int, scale: Double, out: DoubleArray) {
        val qq1 = q + other.q + 1
        val mineU = binomials(p)
        val otherU = binomials(other.p)
        val mineV = binomials(q)
        val otherV = binomials(other.q)
        val myRow = (q + 1) * parts
        val otherRow = (other.q + 1) * other.parts
        val otherC = other.c
        val otherParts = other.parts
        val strideA = other.p + 1
        for (ia in 0 until (p + 1) * strideA) {
            val i = ia / strideA
            val a = ia % strideA
            val alongU = scale * mineU[i] * otherU[a]
            val myBase = i * myRow + k
            val from = a * otherRow + l
            val rowBase = (i + a) * qq1
            for (j in 0..q) {
                val mine = c[myBase + j * parts] * alongU * mineV[j]
                val row = rowBase + j
                for (b in 0..other.q) out[row + b] += mine * otherV[b] * otherC[from + b * otherParts]
            }
        }
    }

    /**
     * The first coefficients of [out], of a polynomial of degrees [pp] and [qq] added by [BernsteinPatch.addScaled], each
     * divided by its place's share: n choose r along u times m choose s along v.
     */
    private fun unscaled(out: DoubleArray, pp: Int, qq: Int) {
        val bothU = binomials(pp)
        val bothV = binomials(qq)
        val qq1 = qq + 1
        for (r in 0..pp) {
            val bu = bothU[r]
            val row = r * qq1
            for (s in 0..qq) out[row + s] /= bu * bothV[s]
        }
    }

    /** The least of its coefficients, of a polynomial of one part. */
    fun least(): Double = c.fold(Double.POSITIVE_INFINITY) { low, x -> min(low, x) }
}

/** [this] cross [other] as one three-part Bernstein polynomial, worked in a single pass over their coefficients. */
internal fun BernsteinPatch.crossPatch(other: BernsteinPatch): BernsteinPatch {
    val axes = TraceNumbers.AXES
    val pp = p + other.p
    val qq = q + other.q
    val out = DoubleArray((pp + 1) * (qq + 1) * axes)
    crossPatchInto(other, out)
    return BernsteinPatch(pp, qq, axes, out)
}

/** [crossPatch]'s coefficients worked into the first of [out], returning how many doubles were written: no array made. */
internal fun BernsteinPatch.crossPatchInto(other: BernsteinPatch, out: DoubleArray): Int {
    val axes = TraceNumbers.AXES
    val pp = p + other.p
    val qq = q + other.q
    val qq1 = qq + 1
    val size = (pp + 1) * qq1 * axes
    out.fill(0.0, 0, size)
    val mineU = binomials(p)
    val otherU = binomials(other.p)
    val mineV = binomials(q)
    val otherV = binomials(other.q)
    val myRow = (q + 1) * axes
    val otherRow = (other.q + 1) * axes
    val otherC = other.c
    val strideA = other.p + 1
    for (ia in 0 until (p + 1) * strideA) {
        val i = ia / strideA
        val a = ia % strideA
        val alongU = mineU[i] * otherU[a]
        val myBase = i * myRow
        val otherBase = a * otherRow
        val rowBase = (i + a) * qq1
        for (j in 0..q) {
            val mScale = alongU * mineV[j]
            val mj = myBase + j * axes
            val mx = c[mj] * mScale
            val my = c[mj + 1] * mScale
            val mz = c[mj + 2] * mScale
            val row = rowBase + j
            for (b in 0..other.q) {
                val ov = otherV[b]
                val ob = otherBase + b * axes
                val ox = otherC[ob]
                val oy = otherC[ob + 1]
                val oz = otherC[ob + 2]
                val idx = (row + b) * axes
                out[idx] += my * ov * oz - mz * ov * oy
                out[idx + 1] += mz * ov * ox - mx * ov * oz
                out[idx + 2] += mx * ov * oy - my * ov * ox
            }
        }
    }
    unscaleAxes(out, pp, qq)
    return size
}

private fun unscaleAxes(out: DoubleArray, pp: Int, qq: Int) {
    val axes = TraceNumbers.AXES
    val qq1 = qq + 1
    val bothU = binomials(pp)
    val bothV = binomials(qq)
    for (r in 0..pp) {
        val bu = bothU[r]
        val row = r * qq1
        for (s in 0..qq) {
            val div = bu * bothV[s]
            val idx = (row + s) * axes
            out[idx] /= div
            out[idx + 1] /= div
            out[idx + 2] /= div
        }
    }
}

/** n choose k for each k, read from Pascal's triangle, as many rows as asked made once and shared by every thread that reads it. */
internal fun binomials(n: Int): DoubleArray {
    // The rows read once: another thread may grow the triangle meanwhile, and rows counted from its size were left empty.
    val known = pascal
    if (n < known.size) return known[n]
    val rows = Array(n + 1) { row -> known.getOrNull(row) ?: DoubleArray(0) }
    for (row in known.size..n) {
        rows[row] = DoubleArray(row + 1) { if (it == 0 || it == row) 1.0 else rows[row - 1][it - 1] + rows[row - 1][it] }
    }
    pascal = rows
    return rows[n]
}

@kotlin.concurrent.Volatile
private var pascal: Array<DoubleArray> = arrayOf(doubleArrayOf(1.0))
