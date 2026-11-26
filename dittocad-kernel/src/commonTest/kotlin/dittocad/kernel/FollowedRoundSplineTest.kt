package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.FaceSide
import dittocad.kernel.geometry.Follow
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.followedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val RADIUS = 60.0
private const val HEIGHT = 12.0
private const val GAP = 1.0

/**
 * A round wall a file writes as one B-spline closed round its whole circle, as a spring's wire or a tyre's side is,
 * beside a round wall just clear of it, the two meeting nowhere: the patches its parameters are halved into to rule out
 * a loop are halved round the circle as well as up it. Measured end to end, a patch round the whole circle is nothing
 * across, for its two ends are one point, and it was only ever halved up: thousands of patches round the whole circle,
 * none narrow enough to rule out, and the meeting searched again from nothing (a nut and its spring, 2026-11-26).
 */
class FollowedRoundSplineTest {
    private val wall = run {
        val w = sqrt(0.5)
        val around =
            listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 4.0),
            listOf(0.0, 0.0, HEIGHT, HEIGHT),
            around.map { (x, y) -> listOf(Vec3(x * RADIUS, y * RADIUS, 0.0), Vec3(x * RADIUS, y * RADIUS, HEIGHT)) },
            around.indices.map { if (it % 2 == 0) listOf(1.0, 1.0) else listOf(w, w) },
        )
    }

    @Test
    fun aWallClosedRoundIsHalvedRoundItToo() {
        val outer = RADIUS + GAP
        val cylinder = Cylinder(Frame(Vec3.ZERO, Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0)), outer)
        val wallBox = Aabb(Vec3(-RADIUS, -RADIUS, 0.0), Vec3(RADIUS, RADIUS, HEIGHT))
        val cylinderBox = Aabb(Vec3(-outer, -outer, 0.0), Vec3(outer, outer, HEIGHT))
        val (low, high) = Vec2(0.0, 0.0) to Vec2(4.0, HEIGHT)
        val sides = listOf(
            FaceSide(wall, low, high, wallBox, listOf(low to Vec2(low.x, high.y))) { true },
            FaceSide(cylinder, Vec2(0.0, 0.0), Vec2(2 * kotlin.math.PI, HEIGHT), cylinderBox, emptyList()) { true },
        )
        val before = TracingWork.patches
        val met = followedBranches(wall, cylinder, cylinderBox, Follow(emptyList(), sides))
        val patches = TracingWork.patches - before
        val curves = assertNotNull(met as? SurfaceIntersection.Curves, "settled by the patches, not searched again ($patches patches)")
        assertEquals(0, curves.curves.size, "the walls meet nowhere")
        assertTrue(patches <= MOST_PATCHES, "$patches patches")
    }

    private companion object {
        const val MOST_PATCHES = 512L
    }
}
