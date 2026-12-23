package dittocad.kernel.construct

import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.TRIANGLE_CORNERS
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * Whether every point of [body] lies within [thickness] of a face that keeps its wall, one not in [open]: a shell's walls
 * then fill it, whatever its faces' surfaces are. The box round the body is divided until each piece is shown to lie
 * within the walls or outside the body. A distance is measured to the body's mesh, which strays from its faces by no
 * more than [stray], and that is counted against it, so what is said is so. A body whose walls only just fill it, or only
 * just leave room, comes to pieces the mesh is too coarse to tell of, and neither is said of it.
 */
internal class WallCover(private val body: Body, private val thickness: Double, open: Set<FaceName>, private val tolerance: Tolerance) {
    private val mesher = Tessellator()

    // How far the display's mesh may stray from the faces.
    private val stray = mesher.chordTolerance
    private val triangles = mesher.mesh(body).orFail().faces.flatMap { mesh ->
        val corners = mesh.triangles
        (0 until corners.size step TRIANGLE_CORNERS).map { at ->
            Triangle(mesh.positions[corners[at]], mesh.positions[corners[at + 1]], mesh.positions[corners[at + 2]], mesh.face.name !in open)
        }
    }
    private val all = Near(triangles)
    private val kept = Near(triangles.filter { it.walled })
    private var pieces = 0

    // As many pieces as it takes to set every face against every triangle.
    private val most = body.faces.size * triangles.size

    /** Whether the walls fill the body; null where that is not settled. */
    val fills: Boolean? by lazy {
        val box = triangles.map { it.box }.reduceOrNull(Aabb::union) ?: return@lazy null
        covered(box.min - Vec3(stray, stray, stray), box.max + Vec3(stray, stray, stray))
    }

    private fun covered(low: Vec3, high: Vec3): Boolean? {
        val centre = (low + high) / 2.0
        val reach = low.distanceTo(high) / 2.0
        val toWall = kept.distance(centre)
        return when {
            toWall + stray + reach <= thickness -> true
            reach <= stray || ++pieces > most -> null
            else -> clear(centre, reach, toWall) ?: halves(low, high, centre)
        }
    }

    /**
     * Whether nothing of the body round [centre], for [reach], lies past the walls, told by [centre] alone, [toWall] from the
     * nearest wall: true where the body is nowhere there, false where [centre] lies in it past them, else null.
     */
    private fun clear(centre: Vec3, reach: Double, toWall: Double): Boolean? {
        val clear = all.distance(centre) - stray
        val past = toWall - stray > thickness
        if (clear <= 0.0 || (clear <= reach && !past)) return null
        return if (outside(centre)) true.takeIf { clear > reach } else false.takeIf { past }
    }

    /** [covered] of both halves of a piece, cut across its longest side. */
    private fun halves(low: Vec3, high: Vec3, centre: Vec3): Boolean? {
        val size = high - low
        val (lower, upper) = when (maxOf(size.x, size.y, size.z)) {
            size.x -> high.copy(x = centre.x) to low.copy(x = centre.x)
            size.y -> high.copy(y = centre.y) to low.copy(y = centre.y)
            else -> high.copy(z = centre.z) to low.copy(z = centre.z)
        }
        val first = covered(low, lower)
        return if (first == true) covered(upper, high) else first
    }

    /** Whether [p], clear of the mesh, lies outside: told by the side of the first triangle met on a straight way to the mesh. */
    private fun outside(p: Vec3): Boolean = all.outside(p, tolerance) ?: (body.locate(p, tolerance) == Containment.OUTSIDE)

    private class Triangle(val a: Vec3, val b: Vec3, val c: Vec3, val walled: Boolean) {
        val box: Aabb get() = Aabb.of(listOf(a, b, c))

        private val normal: Vec3 = (b - a) cross (c - a)

        fun distance(p: Vec3): Double =
            if (over(p)) abs((p - a) dot normal) / normal.length else minOf(toSegment(p, a, b), toSegment(p, b, c), toSegment(p, c, a))

        val centre: Vec3 get() = (a + b + c) / 3.0

        fun outerSide(p: Vec3): Boolean = ((p - a) dot normal) > 0.0

        /**
         * How far along [way] from [p] the triangle is met: without bound where it is not, and not a number where it is met
         * too near its rim, or too much along it, to tell.
         */
        fun met(p: Vec3, way: Vec3, tolerance: Tolerance): Double {
            val slant = way dot normal
            if (abs(slant) <= tolerance.angular * normal.length) return Double.NaN
            val at = ((a - p) dot normal) / slant
            val q = p + way * at
            val inside = listOf(a to b, b to c, c to a).minOf { (from, to) -> ((to - from) cross (q - from)) dot normal }
            val rim = tolerance.angular * (normal dot normal)
            return when {
                at < 0.0 || inside < -rim -> Double.POSITIVE_INFINITY
                inside <= rim -> Double.NaN
                else -> at
            }
        }

        private fun over(p: Vec3): Boolean = (normal dot normal) > 0.0 && along(p, a, b) && along(p, b, c) && along(p, c, a)

        private fun along(p: Vec3, from: Vec3, to: Vec3): Boolean = (((to - from) cross (p - from)) dot normal) >= 0.0

        private fun toSegment(p: Vec3, from: Vec3, to: Vec3): Double {
            val along = to - from
            val square = along dot along
            val t = if (square > 0.0) (((p - from) dot along) / square).coerceIn(0.0, 1.0) else 0.0
            return p.distanceTo(from + along * t)
        }
    }

    private class Near(private val triangles: List<Triangle>) {
        private val tree = BoxTree(triangles.map { it.box })

        /** How far [p] is from the nearest triangle; without bound where there is none. */
        fun distance(p: Vec3): Double = nearest(p)?.distance(p) ?: Double.POSITIVE_INFINITY

        /** Whether [p] lies on the outer side of the first triangle met on the way to its nearest one's middle; null where that does not tell. */
        fun outside(p: Vec3, tolerance: Tolerance): Boolean? {
            val to = nearest(p)?.centre ?: return null
            val length = p.distanceTo(to)
            val way = (to - p) / length
            val met = tree.meeting(p, way, length, 0.0).map { triangles[it] to triangles[it].met(p, way, tolerance) }
            if (met.any { it.second.isNaN() }) return null
            return met.minByOrNull { it.second }?.takeIf { it.second.isFinite() }?.first?.outerSide(p)
        }

        private fun nearest(p: Vec3): Triangle? = tree.nearestByGap(p) { at, _ -> triangles[at].distance(p) }?.let(triangles::get)
    }
}
