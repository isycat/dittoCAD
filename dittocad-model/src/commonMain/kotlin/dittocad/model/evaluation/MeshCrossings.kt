package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh

/**
 * Whether two bodies' meshes cross each other, each triangle reaching more than [depth] millimetres past the other's
 * plane on both sides, and a point that far into both, beside where they cross, lies inside both bodies' exact faces: a
 * thin sliver passing between the points [Collisions] asks is found so, while faces that touch, rest flat on each other
 * or fit round each other (a pin in its hole), whose meshes differ from them within [depth], never are.
 */
internal class MeshCrossings(private val depth: Double) {
    /** How many pairs of triangles have been compared, the work counted: only those whose boxes meet are. */
    var pairsAsked = 0
        private set

    /** Whether [one], placed in [other]'s coordinates by [into], crosses [other], [inBoth] saying of a point there whether it is inside both. */
    fun cross(one: BodyMesh, into: Transform, other: BodyMesh, inBoth: (Vec3) -> Boolean): Boolean {
        val theirBox = other.box ?: return false
        val mine = one.faces.filter { it.positions.isNotEmpty() }.flatMap { face ->
            if (!placedBox(face, into).overlaps(theirBox, depth)) emptyList() else triangles(face, into)
        }
        if (mine.isEmpty()) return false
        val myBox = mine.map { it.box }.reduce(Aabb::union)
        val theirs = other.faces.filter {
            it.positions.isNotEmpty() && faceBox(it).overlaps(myBox, depth)
        }.flatMap { triangles(it, Transform.IDENTITY) }
        return mine.any { a -> theirs.any { b -> a.box.overlaps(b.box) && crossing(a, b, inBoth) } }
    }

    private fun crossing(a: Triangle, b: Triangle, inBoth: (Vec3) -> Boolean): Boolean {
        pairsAsked++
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

    private class Triangle(val corners: List<Vec3>) {
        val normal: Vec3 = ((corners[1] - corners[0]) cross (corners[2] - corners[0])).let { n ->
            n.length.let { if (it == 0.0) n else n / it }
        }
        val box = Aabb.of(corners)
    }

    // The triangles of [face], placed by [at], none of them without area.
    private fun triangles(face: FaceMesh, at: Transform): List<Triangle> {
        val points = face.positions.map(at::point)
        return (face.triangles.indices step CORNERS).map { first ->
            Triangle((0 until CORNERS).map { points[face.triangles[first + it]] })
        }.filter { it.normal.length > 0.0 }
    }

    private fun faceBox(face: FaceMesh) = boxes.getOrPut(face) {
        if (boxes.size >= KEPT) boxes.clear()
        Aabb.of(face.positions)
    }

    private fun placedBox(face: FaceMesh, at: Transform) = Interference.placedBox(faceBox(face), at)

    private val boxes = HashMap<FaceMesh, Aabb>()

    private companion object {
        const val CORNERS = 3

        // Each way off both triangles' planes a point beside their crossing is asked, the side inside each not known.
        val SIDES = listOf(1.0 to 1.0, 1.0 to -1.0, -1.0 to 1.0, -1.0 to -1.0)

        // Face meshes whose boxes are kept, the last few thousand asked about.
        const val KEPT = 4096
    }
}
