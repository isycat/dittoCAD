package dittocad.model.evaluation

import dittocad.kernel.math.Vec3

/**
 * Whether two triangles of two bodies' meshes cross each other, each reaching more than [depth] millimetres past the
 * other's plane on both sides, and a point that far into both, beside where they cross, lies inside both bodies' exact
 * faces: faces that touch, rest flat on each other or fit round each other (a pin in its hole), whose meshes differ from
 * them within [depth], never do. Which triangles are near each other is found by their trees ([MeshTree]).
 */
internal class MeshCrossings(private val depth: Double) {
    /** Whether triangles [a] and [b] cross deeper than [depth], [inBoth] saying of a point beside where they do whether it is inside both bodies. */
    fun cross(a: Triangle, b: Triangle, inBoth: (Vec3) -> Boolean): Boolean {
        Collisions.trianglePairsAsked++
        val onB = a.corners.map { b.normal dot (it - b.corners[0]) }
        val onA = b.corners.map { a.normal dot (it - a.corners[0]) }
        val middle = if (throughBy(onB) && throughBy(onA)) sharedMiddle(a, onB, b, onA) else null
        return middle != null && SIDES.any { (towardA, towardB) -> inBoth(middle + (a.normal * towardA + b.normal * towardB) * depth) }
    }

    /**
     * The middle of where [a] and [b] cross, each corner of one the given distances from the other's plane; null where
     * the two spans they cross along overlap by [depth] or less.
     */
    private fun sharedMiddle(a: Triangle, onB: List<Double>, b: Triangle, onA: List<Double>): Vec3? {
        val along = (a.normal cross b.normal).takeIf { it.length > 0.0 }?.let { it / it.length } ?: return null
        val aMet = met(a, onB).sortedBy { along dot it }
        val bMet = met(b, onA).map { along dot it }
        val (aFrom, aTo) = (along dot aMet.first()) to (along dot aMet.last())
        val (from, to) = maxOf(aFrom, bMet.min()) to minOf(aTo, bMet.max())
        return if (to - from <= depth || aTo - aFrom <= 0.0) {
            null
        } else {
            aMet.first() + (aMet.last() - aMet.first()) * (((from + to) / 2 - aFrom) / (aTo - aFrom))
        }
    }

    // Whether distances from a plane reach past [depth] on both its sides.
    private fun throughBy(distances: List<Double>) = distances.max() > depth && distances.min() < -depth

    /** Where [triangle]'s sides meet the other's plane, its corners [distances] from it. */
    private fun met(triangle: Triangle, distances: List<Double>): List<Vec3> = (0..2).flatMap { i ->
        val j = (i + 1) % CORNERS
        val (di, dj) = distances[i] to distances[j]
        val (pi, pj) = triangle.corners[i] to triangle.corners[j]
        when {
            di == 0.0 -> listOf(pi)
            di * dj < 0.0 -> listOf(pi + (pj - pi) * (di / (di - dj)))
            else -> emptyList()
        }
    }

    /** Whether [point] lies within [depth] of [triangle]: on it, as far as the meshes tell. */
    fun within(point: Vec3, triangle: Triangle): Boolean = nearestOn(triangle, point).distanceTo(point) <= depth

    /**
     * The point of [triangle] nearest [p]: its foot on the triangle's plane where that falls within all three sides,
     * else the nearest of the points nearest it on the sides.
     */
    private fun nearestOn(triangle: Triangle, p: Vec3): Vec3 {
        val corners = triangle.corners
        val foot = p - triangle.normal * (triangle.normal dot (p - corners[0]))
        val sides = (0 until CORNERS).map { corners[it] to corners[(it + 1) % CORNERS] }
        val inside = triangle.normal != Vec3.ZERO &&
            sides.all { (from, to) -> ((to - from) cross (foot - from)) dot triangle.normal >= 0.0 }
        return if (inside) foot else sides.map { (from, to) -> nearestOnSide(from, to, p) }.minBy { it.distanceTo(p) }
    }

    /** The point of the side from [from] to [to] nearest [p]. */
    private fun nearestOnSide(from: Vec3, to: Vec3, p: Vec3): Vec3 {
        val along = to - from
        val squared = along dot along
        return if (squared == 0.0) from else from + along * ((along dot (p - from)) / squared).coerceIn(0.0, 1.0)
    }

    /** A triangle, its corners placed: its unit normal, nought for one without area, and its middle. */
    class Triangle(val corners: List<Vec3>) {
        val normal: Vec3 = ((corners[1] - corners[0]) cross (corners[2] - corners[0])).let { n ->
            n.length.let { if (it == 0.0) n else n / it }
        }
        val middle: Vec3 get() = (corners[0] + corners[1] + corners[2]) / CORNERS.toDouble()
    }

    private companion object {
        const val CORNERS = 3

        // Each way off both triangles' planes a point beside their crossing is asked, the side inside each not known.
        val SIDES = listOf(1.0 to 1.0, 1.0 to -1.0, -1.0 to 1.0, -1.0 to -1.0)
    }
}
