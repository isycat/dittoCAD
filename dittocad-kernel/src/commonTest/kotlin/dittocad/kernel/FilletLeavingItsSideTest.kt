package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.ballClearOf
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A fillet's surface cut by the face it ends on must meet that face in one curve from the ring at one end of its centre
 * path to the ring at the other. Where a ball between the two lies wholly clear of the face, as a set screw's socket
 * fillet rolled over its drilled rim rises clear of the next flat, no such curve exists, and it is said at once rather
 * than searched for round the corner. A plane's, cylinder's, sphere's and torus's signed distance changes by no more
 * than the point moves, so a ball further from one than its radius is clear of all of it.
 */
class FilletLeavingItsSideTest {
    private val torus = Torus(Frame.WORLD, MAJOR, MINOR)
    private val cylinder = Cylinder(Frame(Vec3(MAJOR, 0.0, HEIGHT), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 0.0, 1.0)), RADIUS)

    /** A centre path traced where the torus and the cylinder meet, between two of its points, and the plane through their chord square to the way it bows. */
    private fun spine(): Pair<IntersectionCurve, Plane> {
        val found = assertIs<SurfaceIntersection.Curves>(intersect(torus, cylinder, Tolerance.DEFAULT, box()))
        val whole = assertIs<IntersectionCurve>(found.curves.first())
        val length = whole.trace.lengths.last()
        val path = whole.between(length * FROM, length * TO)
        val points = path.trace.points
        val (start, end) = points.first() to points.last()
        val chord = (end - start).normalized()
        val bow = (points[points.size / 2] - start).let { it - chord * (it dot chord) }
        return path to Plane(Frame.fromZ(start, bow, chord))
    }

    @Test
    fun aBallClearOfTheFaceBetweenTheEndsIsFound() {
        val (path, plane) = spine()
        val bow = path.trace.points.maxOf { plane.signedDistance(it) }
        assertTrue(bow > 0.0, "the path bows from its chord")
        val narrow = Pipe(path, bow * NARROW, torus, -PI)
        val clear = assertNotNull(narrow.ballClearOf(plane, Tolerance.DEFAULT), "a ball narrower than the bow lies clear between the ends")
        assertTrue(abs(plane.signedDistance(clear)) > narrow.radius)
        // Halfway up the bow, every ball as wide as the path strays from that plane reaches it.
        val halfway = Plane(plane.frame.copy(origin = plane.frame.origin + plane.frame.z * (bow / 2)))
        val strays = path.trace.points.maxOf { abs(halfway.signedDistance(it)) }
        assertNull(Pipe(path, strays, torus, -PI).ballClearOf(halfway, Tolerance.DEFAULT), "every ball reaches the plane")
    }

    @Test
    fun theDistanceToAQuadricGrowsNoFasterThanThePointMoves() {
        val frame = Frame.fromZ(Vec3(0.3, -0.2, 0.1), Vec3(0.2, 0.5, 1.0), Vec3(1.0, 0.0, -0.1))
        val surfaces = listOf(Plane(frame), Cylinder(frame, 1.3), Sphere(frame, 0.9), Torus(frame, 2.0, 0.7))
        val grid = (-SAMPLES..SAMPLES).map { it * STEP }
        val points = grid.flatMap { x -> grid.flatMap { y -> grid.map { z -> Vec3(x, y, z) } } }
        surfaces.forEach { surface ->
            val on = grid.flatMap { u -> grid.map { v -> surface.point(Vec2(u, v)) } }
            points.forEach { p ->
                val nearest = on.minOf { it.distanceTo(p) }
                assertTrue(abs(surface.signedDistance(p)) <= nearest + ROUNDING, "$surface at $p")
            }
        }
    }

    private fun box() = Aabb(Vec3(MAJOR - REACH, -ALONG, -REACH), Vec3(MAJOR + REACH, ALONG, REACH))

    private companion object {
        const val MAJOR = 5.0
        const val MINOR = 1.0
        const val HEIGHT = 0.401
        const val RADIUS = 0.6
        const val ALONG = 1.5
        const val REACH = 2.0
        const val FROM = 0.2
        const val TO = 0.8
        const val NARROW = 0.4
        const val SAMPLES = 6
        const val STEP = 0.5
        const val ROUNDING = 1e-9
    }
}
