package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.CircularCorners
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.edgesMeeting
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CircularCornersTest {
    private val fit = Tolerance.DEFAULT
    private val thickness = 0.5

    private fun post(slope: Double, floor: Double = 2.0, radius: Double = 4.0): Body {
        val section = listOf(
            Vec2(0.0, 0.0),
            Vec2(7.0, 0.0),
            Vec2(7.0, floor),
            Vec2(radius, floor),
            Vec2(radius + 3.0 * slope, 5.0),
            Vec2(0.0, 5.0),
        )
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(section), frame, axis, PI / 2, "post").orThrow()
    }

    private fun volume(slope: Double): Double {
        val upper = 4.0 - thickness * sqrt(1.0 + slope * slope)
        val lower = upper - thickness * slope
        val core = (upper * upper + upper * lower + lower * lower) / 3.0
        return PI * thickness * (4.0 * 4.0 - core) / 4.0
    }

    @Test
    fun onlyTheExposedArcIsFilledToTheInsetFloor() {
        for (slope in listOf(0.0, 0.25, -0.25)) {
            val part = post(slope)
            val corners = CircularCorners(thickness, fit, part)
            val joins = assertNotNull(corners.joins(part.faces, emptySet()) { part.edgesMeeting(it.bounds, thickness + fit.linear) })
            val fill = joins.single()
            assertTrue(BodyCheck.findings(fill, fit).isEmpty())
            assertEquals(volume(slope), fill.properties.volume, fit.linear)
            assertEquals(2.0 - thickness, fill.bounds.min.z, fit.linear)
            assertEquals(2.0, fill.bounds.max.z, fit.linear)
            assertTrue(assertNotNull(corners.joins(part.faces, emptySet()) { emptyList() }).isEmpty())
        }
    }

    @Test
    fun aWallThatConsumesTheRadiusFillsTheSectorUpToTheAxis() {
        fun filled(slope: Double, radius: Double): Double {
            val part = post(slope, radius = radius)
            val corners = CircularCorners(thickness, fit, part)
            val joins = assertNotNull(corners.joins(part.faces, emptySet()) { part.edgesMeeting(it.bounds, thickness + fit.linear) })
            return checkedProperties(joins.single()).volume
        }

        fun sector(radius: Double) = PI * radius * radius * thickness / 4.0
        for (r in listOf(0.1, 0.3, thickness)) assertEquals(sector(r), filled(0.0, r), fit.linear)
        // The shifted cone starts at radius 3/16 and reaches the axis halfway down.
        val radius = 13.0 / 16.0
        val removed = sector(3.0 / 16.0) / 6.0
        assertEquals(sector(radius) - removed, filled(0.75, radius), fit.linear)
    }

    @Test
    fun onlyAClipBetweenTheTwoFloorHeightsNeedsTheRestOfTheWall() {
        val part = post(0.0)
        val corners = CircularCorners(thickness, fit, part)

        fun from(height: Double): List<Body> {
            val clipped = post(0.0, height)
            return assertNotNull(corners.joins(part.faces, emptySet()) { clipped.edgesMeeting(it.bounds, thickness + fit.linear) })
        }

        assertEquals(volume(0.0), from(2.0 - thickness / 2).single().properties.volume, fit.linear)
        assertTrue(from(2.0 - thickness).isEmpty())
        assertTrue(from(2.0 + thickness / 2).isEmpty())
    }

    @Test
    fun distantPartsAddNoRimsToTheSearch() {
        val post = post(0.0)
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * it), "far$it").faces }
            val group = Body(post.faces + far)
            val corners = CircularCorners(thickness, fit, group)
            var seen = 0
            val joins = corners.joins(post.faces, emptySet()) { edge ->
                group.edgesMeeting(edge.bounds, thickness + fit.linear).also { seen += it.size }
            }
            assertEquals(volume(0.0), assertNotNull(joins).single().properties.volume, fit.linear)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
