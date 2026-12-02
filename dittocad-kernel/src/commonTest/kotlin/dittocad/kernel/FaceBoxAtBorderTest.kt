package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.FaceSide
import dittocad.kernel.geometry.Follow
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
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

/**
 * A face's box of parameters stops at its spline's border, and the lines it stops along are searched for the curve.
 * Past the border the last piece's polynomial carried on is no part of the surface: a quarter cone whose apex lies just
 * past its narrow end has no normal there, and its offset's points jump by twice the offset across patches a millionth
 * wide, which never settle (cup, 338,000 patches in one face move). Inside the border the patches settle at once, and
 * a loop running past the border is still found: the lines the box was cut along are its seams, searched first.
 */
class FaceBoxAtBorderTest {
    private val unit = Vec2(0.0, 0.0) to Vec2(1.0, 1.0)

    /** The lines the box [unit] is cut along at each border. */
    private val borders = listOf(
        Vec2(0.0, 0.0) to Vec2(0.0, 1.0),
        Vec2(1.0, 0.0) to Vec2(1.0, 1.0),
        Vec2(0.0, 0.0) to Vec2(1.0, 0.0),
        Vec2(0.0, 1.0) to Vec2(1.0, 1.0),
    )

    /** A quarter cone from radius [NARROW] at z = 0 to [WIDE] at [TALL], its apex a twentieth of its length past its narrow end. */
    private val cone = run {
        val w = sqrt(HALF)
        val row = { r: Double, z: Double -> listOf(Vec3(r, 0.0, z), Vec3(r, r, z), Vec3(0.0, r, z)) }
        BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            row(NARROW, 0.0).zip(row(WIDE, TALL)) { a, b -> listOf(a, b) },
            listOf(listOf(1.0, 1.0), listOf(w, w), listOf(1.0, 1.0)),
        )
    }

    @Test
    fun anOffsetWhoseSplineClosesJustPastItsBorderSettlesInsideIt() {
        val offset = OffsetSurface(cone, OFFSET)
        val plane = Plane(Frame(Vec3(0.0, 0.0, LEVEL), Vec3.X, Vec3.Y))
        val box = Aabb(Vec3(-REACH, -REACH, -REACH), Vec3(REACH, REACH, REACH))
        val sides = listOf(
            FaceSide(offset, unit.first, unit.second, box, borders) { true },
            FaceSide(plane, Vec2(-REACH, -REACH), Vec2(REACH, REACH), box, emptyList()) { true },
        )
        val (patches, unfollowed) = TracingWork.patches to TracingWork.unfollowed
        val met = followedBranches(offset, plane, box, Follow(emptyList(), sides))
        val halved = TracingWork.patches - patches
        val curves = assertNotNull(met as? SurfaceIntersection.Curves, "settled by the patches, not searched again ($halved patches)")
        assertEquals(1, curves.curves.size, "the plane cuts the offset once across")
        assertEquals(unfollowed, TracingWork.unfollowed)
        assertTrue(halved <= MOST_PATCHES, "$halved patches")
    }

    @Test
    fun aLoopRunningPastTheBorderIsStillFound() {
        val sheet = BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, SHEET, 0.0)), listOf(Vec3(SHEET, 0.0, 0.0), Vec3(SHEET, SHEET, 0.0))),
        )
        // A ball on the sheet's edge: the circle where they meet runs half on the sheet and half past its border.
        val ball = Sphere(Frame(Vec3(SHEET, SHEET * HALF, 0.0), Vec3.X, Vec3.Y), BALL)
        val box = Aabb(Vec3(-REACH, -REACH, -REACH), Vec3(REACH, REACH, REACH))
        val sides = listOf(
            FaceSide(sheet, unit.first, unit.second, box, borders) { true },
            FaceSide(ball, Vec2(0.0, -HALF_TURN), Vec2(2 * HALF_TURN, HALF_TURN), box, emptyList()) { true },
        )
        val met = followedBranches(sheet, ball, box, Follow(emptyList(), sides))
        val curves = assertNotNull(met as? SurfaceIntersection.Curves, "settled, not searched again")
        assertTrue(curves.curves.isNotEmpty(), "the circle where the ball meets the sheet is found")
    }

    private companion object {
        const val HALF = 0.5
        const val NARROW = 0.5
        const val WIDE = 10.5
        const val TALL = 10.0
        const val OFFSET = 2.0
        const val LEVEL = 0.3
        const val REACH = 15.0
        const val SHEET = 10.0
        const val BALL = 1.0
        const val HALF_TURN = kotlin.math.PI / 2
        const val MOST_PATCHES = 512L
    }
}
