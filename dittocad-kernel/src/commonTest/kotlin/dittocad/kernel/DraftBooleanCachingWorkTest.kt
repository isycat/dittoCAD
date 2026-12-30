package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.DraftBoolean
import dittocad.kernel.construct.DraftBooleanWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.boxMaxSigned
import dittocad.kernel.construct.boxMinSigned
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DraftBooleanCachingWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun boxSignedRangeMatchesExactPlaneExtremes() {
        val box = Aabb(Vec3(-2.0, 1.0, 3.0), Vec3(4.0, 5.0, 9.0))
        val plane = Plane(Frame.fromZ(Vec3(1.0, 2.0, 3.0), Vec3(1.0, -2.0, 3.0).normalized()))
        val corners = listOf(-2.0, 4.0).flatMap { x ->
            listOf(1.0, 5.0).flatMap { y -> listOf(3.0, 9.0).map { z -> Vec3(x, y, z) } }
        }
        for (keepPositive in listOf(true, false)) {
            val sign = if (keepPositive) 1.0 else -1.0
            val expectedMin = corners.minOf { plane.signedDistance(it) * sign }
            val expectedMax = corners.maxOf { plane.signedDistance(it) * sign }
            assertNear(expectedMin, boxMinSigned(box, plane, keepPositive))
            assertNear(expectedMax, boxMaxSigned(box, plane, keepPositive))
        }
    }

    @Test
    fun coaxialDraftSkipsRayIntersectionsOnHorizontalCapsAcrossScale() {
        val counts = listOf(10, 1000).map { count ->
            val disc = Solids.extrude(Profile.circle(RADIUS), Frame.WORLD, HEIGHT, "cyl").orThrow()
            val wall = disc.faces.single { it.surface is Cylinder }
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val stock = Body(disc.faces + others)
            val before = DraftBooleanWork.skippedCapRays
            val drafted = assertNotNull(DraftBoolean.draftedOrNull(stock, wall.name, ANGLE, Frame.WORLD, fit))
            assertEquals(emptyList(), BodyCheck.findingsSince(drafted, listOf(stock), fit))
            val rTop = RADIUS - HEIGHT * tan(ANGLE)
            val expectedLoss = MassProperties.of(disc).volume - PI * HEIGHT * (RADIUS * RADIUS + RADIUS * rTop + rTop * rTop) / 3.0
            assertNear(expectedLoss, MassProperties.taken(stock, drafted, wall.bounds), 1e-2)
            DraftBooleanWork.skippedCapRays - before
        }
        assertTrue(counts.first() > 0L)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun planarDraftWithSplitCoplanarWallsSkipsDuplicateWallClipsAndMatchesVolume() {
        val block = box(20.0, 20.0, 10.0)
        val notch = Solids.extrude(Profile.rectangle(4.0, 4.0, Vec2(8.0, 0.0)), Frame.WORLD, 4.0, "notch").orThrow()
        val stock = Booleans.subtract(block, notch).orThrow()
        val top = stock.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        val neutral = Frame(Vec3(0.0, 0.0, 5.0), Vec3.Y, Vec3.Z)
        val drafted = assertNotNull(DraftBoolean.draftedOrNull(stock, top.name, ANGLE, neutral, fit))
        assertEquals(emptyList(), BodyCheck.findingsSince(drafted, listOf(stock), fit))
        assertTrue(MassProperties.of(drafted).volume > 0.0)
    }

    private companion object {
        const val RADIUS = 8.0
        const val HEIGHT = 6.0
        const val ANGLE = 5.0 * PI / 180.0
    }
}
