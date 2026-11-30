package dittocad.model.evaluation

import dittocad.kernel.math.Vec3
import dittocad.model.evaluation.MeshOverlap.AXES
import dittocad.model.evaluation.MeshOverlap.CORNERS

/** How near two triangles of meshes come, each given as nine numbers, three corners of three. */
internal object TriangleGap {
    /**
     * Whether triangles [a] and [b] come within [near] of each other: an edge of one crosses the other, or a corner of
     * one lies within [near] of the other, or an edge of one within [near] of an edge of the other. Two triangles
     * that do not cross are nearest at a corner of one or between an edge of each.
     */
    fun within(a: DoubleArray, b: DoubleArray, near: Double): Boolean {
        val reach = near * near
        return cornerWithin(a, b, reach) || cornerWithin(b, a, reach) || edgesWithin(a, b, reach) || crosses(a, b) || crosses(b, a)
    }

    private fun corner(t: DoubleArray, k: Int): Vec3 = Vec3(t[k * AXES], t[k * AXES + 1], t[k * AXES + 2])

    private fun cornerWithin(t: DoubleArray, other: DoubleArray, reach: Double): Boolean =
        (0 until CORNERS).any { k -> squaredDistance(other, 0, t[k * AXES], t[k * AXES + 1], t[k * AXES + 2]) <= reach }

    private fun edgesWithin(a: DoubleArray, b: DoubleArray, reach: Double): Boolean = (0 until CORNERS).any { i ->
        (0 until CORNERS).any { j ->
            segmentsSquared(corner(a, i), corner(a, (i + 1) % CORNERS), corner(b, j), corner(b, (j + 1) % CORNERS)) <= reach
        }
    }

    /** Whether an edge of [t] passes through [other], ends on its plane included; one lying in its plane is told by the distances. */
    private fun crosses(t: DoubleArray, other: DoubleArray): Boolean {
        val (o0, o1, o2) = Triple(corner(other, 0), corner(other, 1), corner(other, 2))
        val normal = (o1 - o0) cross (o2 - o0)
        if (normal.length == 0.0) return false
        return (0 until CORNERS).any { k ->
            val (p, q) = corner(t, k) to corner(t, (k + 1) % CORNERS)
            val (dp, dq) = (normal dot (p - o0)) to (normal dot (q - o0))
            if (dp * dq > 0.0 || dp == dq) return@any false
            val x = p + (q - p) * (dp / (dp - dq))
            listOf(o0 to o1, o1 to o2, o2 to o0).all { (from, to) -> (((to - from) cross (x - from)) dot normal) >= 0.0 }
        }
    }

    /** The squared distance between segments [p1]-[q1] and [p2]-[q2] (Ericson, Real-Time Collision Detection, 5.1.9). */
    private fun segmentsSquared(p1: Vec3, q1: Vec3, p2: Vec3, q2: Vec3): Double {
        val d1 = q1 - p1
        val d2 = q2 - p2
        val r = p1 - p2
        val a = d1 dot d1
        val e = d2 dot d2
        val f = d2 dot r
        // The two parameters kept as numbers, not a pair: a pair boxed each, 0.5 GB of the RC buggy's collision search.
        var s = 0.0
        var t = 0.0
        if (a == 0.0) {
            if (e != 0.0) t = (f / e).coerceIn(0.0, 1.0)
        } else {
            val c = d1 dot r
            if (e == 0.0) {
                s = (-c / a).coerceIn(0.0, 1.0)
            } else {
                val b = d1 dot d2
                val denominator = a * e - b * b
                val first = if (denominator != 0.0) ((b * f - c * e) / denominator).coerceIn(0.0, 1.0) else 0.0
                val second = (b * first + f) / e
                s = when {
                    second < 0.0 -> (-c / a).coerceIn(0.0, 1.0)
                    second > 1.0 -> ((b - c) / a).coerceIn(0.0, 1.0)
                    else -> first
                }
                t = second.coerceIn(0.0, 1.0)
            }
        }
        val gap = (p1 + d1 * s) - (p2 + d2 * t)
        return gap dot gap
    }

    /**
     * The squared distance from the point at [px], [py], [pz] to the triangle whose corners are the nine numbers of
     * [c] from [base]: to its nearest point, inside it or on its sides (Ericson, Real-Time Collision Detection, 5.1.5).
     */
    @Suppress("CyclomaticComplexMethod", "LongMethod", "ReturnCount")
    fun squaredDistance(c: DoubleArray, base: Int, px: Double, py: Double, pz: Double): Double {
        val ax = c[base]
        val ay = c[base + 1]
        val az = c[base + 2]
        val abx = c[base + 3] - ax
        val aby = c[base + 4] - ay
        val abz = c[base + 5] - az
        val acx = c[base + 6] - ax
        val acy = c[base + 7] - ay
        val acz = c[base + 8] - az
        val apx = px - ax
        val apy = py - ay
        val apz = pz - az
        val d1 = abx * apx + aby * apy + abz * apz
        val d2 = acx * apx + acy * apy + acz * apz
        if (d1 <= 0.0 && d2 <= 0.0) return squared(apx, apy, apz)
        val bpx = px - c[base + 3]
        val bpy = py - c[base + 4]
        val bpz = pz - c[base + 5]
        val d3 = abx * bpx + aby * bpy + abz * bpz
        val d4 = acx * bpx + acy * bpy + acz * bpz
        if (d3 >= 0.0 && d4 <= d3) return squared(bpx, bpy, bpz)
        val vc = d1 * d4 - d3 * d2
        if (vc <= 0.0 && d1 >= 0.0 && d3 <= 0.0) {
            val v = d1 / (d1 - d3)
            return squared(apx - v * abx, apy - v * aby, apz - v * abz)
        }
        val cpx = px - c[base + 6]
        val cpy = py - c[base + 7]
        val cpz = pz - c[base + 8]
        val d5 = abx * cpx + aby * cpy + abz * cpz
        val d6 = acx * cpx + acy * cpy + acz * cpz
        if (d6 >= 0.0 && d5 <= d6) return squared(cpx, cpy, cpz)
        val vb = d5 * d2 - d1 * d6
        if (vb <= 0.0 && d2 >= 0.0 && d6 <= 0.0) {
            val w = d2 / (d2 - d6)
            return squared(apx - w * acx, apy - w * acy, apz - w * acz)
        }
        val va = d3 * d6 - d5 * d4
        if (va <= 0.0 && d4 - d3 >= 0.0 && d5 - d6 >= 0.0) {
            val w = (d4 - d3) / (d4 - d3 + (d5 - d6))
            val bcx = c[base + 6] - c[base + 3]
            val bcy = c[base + 7] - c[base + 4]
            val bcz = c[base + 8] - c[base + 5]
            return squared(bpx - w * bcx, bpy - w * bcy, bpz - w * bcz)
        }
        val denominator = 1.0 / (va + vb + vc)
        val v = vb * denominator
        val w = vc * denominator
        return squared(apx - abx * v - acx * w, apy - aby * v - acy * w, apz - abz * v - acz * w)
    }

    private fun squared(x: Double, y: Double, z: Double): Double = x * x + y * y + z * z
}
