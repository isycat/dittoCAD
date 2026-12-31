package dittocad.kernel

import dittocad.kernel.check.facesMeasured
import dittocad.kernel.construct.FaceVanishing
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SpanPatchWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PastWallsTest {
    private val pull = 1.5

    private fun blank(sharp: Boolean = false): Body {
        val start = Vec2(-2.0, 0.0)
        val left = Vec2(-3.0, 0.0)
        val right = Vec2(3.0, 0.0)
        val rim = buildList {
            add(Segment.LineTo(Vec2(2.0, 0.0)))
            if (sharp) {
                add(Segment.ArcTo(Vec2(0.0, 4.0), left, true))
            } else {
                val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
                val bow = listOf(Vec3(1.0, 3.0, 0.0), Vec3(0.0, 3.2, 0.0), Vec3(-1.0, 3.0, 0.0))
                add(Segment.ArcTo(Vec2(1.0, 3.0), left, true))
                add(Segment.CurveTo(Vec2(-1.0, 3.0), BSplineCurve(2, knots, bow)))
            }
            add(Segment.ArcTo(start, right, true))
        }
        return Solids.extrude(Profile(ProfileLoop.Path(start, rim)), Frame.WORLD, 5.0, "strip").orThrow()
    }

    @Test
    fun aBowPulledPastBothWallsLeavesTheirRidge() {
        val stock = blank()
        val bow = stock.faces.single { it.surface is BSplineSurface }
        assertNull(FaceVanishing.strip(stock, bow, 0.6, Tolerance.DEFAULT))
        val moved = Shells.moveFace(stock, bow.name, pull).orThrow()
        val sharp = blank(sharp = true)
        val expected = checkedProperties(sharp)
        val actual = checkedProperties(moved)
        assertNear(expected.volume, actual.volume)
        assertNear(expected.area, actual.area)
        assertEquals(sharp.faces.size, moved.faces.size)
        val walls = moved.faces.filter { it.surface is Cylinder }
        val ridge = walls.first().edges.single { it in walls.last().edges }
        assertNear(Vec3(0.0, 4.0, 2.5), ridge.midpoint)
    }

    @Test
    fun onlyTheFacesThatMeetTheBowAreMeasured() {
        fun measured(count: Int): Pair<Long, Long> {
            val part = blank()
            val bow = part.faces.single { it.surface is BSplineSurface }
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val group = Body(part.faces + others)
            val before = facesMeasured
            val spans = SpanPatchWork.made
            val made = assertNotNull(FaceVanishing.strip(group, bow, pull, Tolerance.DEFAULT))
            val reads = facesMeasured - before
            assertSame(others.last(), made.faceCalled(others.last().name))
            return reads to (SpanPatchWork.made - spans)
        }
        val small = measured(10)
        assertTrue(small.first > 0 && small.second > 0)
        assertEquals(small, measured(1000))
    }
}
