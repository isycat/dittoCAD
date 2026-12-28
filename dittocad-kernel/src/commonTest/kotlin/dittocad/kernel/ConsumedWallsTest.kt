package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.ConsumedWalls
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConsumedWallsTest {
    private fun pocket(width: Double): Body {
        val start = Vec2(6.0, 4.0)
        val profile = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(18.0, 4.0)),
                Segment.LineTo(Vec2(18.0, 10.4)),
                Segment.LineTo(Vec2(2.8, 10.4)),
                Segment.ArcTo(start, Vec2(6.0, 8.0), true),
            ),
        )
        val tool = Solids.extrude(Profile(profile), Frame(Vec3.X * 2.0, Vec3.Y, Vec3.Z), width, "pocket").orThrow()
        return Booleans.subtract(box(24.0, 20.0, 8.0), tool).orThrow()
    }

    private fun Body.flatAt(z: Double) = faces.single { face ->
        face.surface is Plane && face.edges.all { edge -> abs(edge.midpoint.z - z) < Tolerance.DEFAULT.linear }
    }

    private fun restore(stock: Body): Body? {
        val gap = stock.faces.single { it.surface is Cylinder }
        val recovery = ConsumedWalls(stock, Tolerance.DEFAULT)
        return recovery.restored(listOf(gap), stock.flatAt(4.0), stock.flatAt(8.0), emptyList())
    }

    @Test
    fun aRoundThatReachesTheLipLeavesTheInnerWallOfThePocket() {
        val stock = pocket(20.0)
        val picked = stock.faces.single { it.surface is Cylinder }
        val sharp = assertNotNull(restore(stock))
        assertEquals(emptyList(), BodyCheck.findings(sharp))
        assertNull(sharp.faceCalled(picked.name))
        val wall = sharp.facesAnswering(picked.name).single()
        assertTrue(wall.surface is Plane)
        wall.edges.forEach { assertEquals(2.0, it.midpoint.y, Tolerance.DEFAULT.linear) }
        assertEquals(24.0 * 20.0 * 8.0 - 20.0 * 16.0 * 4.0, sharp.properties.volume, Tolerance.DEFAULT.linear)
    }

    @Test
    fun differentWallThicknessesGiveNoUniqueInnerRim() {
        assertNull(restore(pocket(19.0)))
    }

    @Test
    fun onlyTheRimAndTheSidesOfThePocketGiveTheWall() {
        val rim = pocket(20.0)
        fun reads(count: Int): Int {
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (30.0 + 2.0 * i), "other$i") }
            val stock = Body(rim.faces + others.flatMap { it.faces })
            var visits = 0
            val recovery = ConsumedWalls(stock, Tolerance.DEFAULT) { face ->
                stock.facesBeside(face).also { visits += it.size }
            }
            val gap = rim.faces.single { it.surface is Cylinder }
            val change = recovery.across(listOf(gap), rim.flatAt(4.0), rim.flatAt(8.0), emptyList())
            assertTrue(assertNotNull(change).surfaceOf(gap) is Plane)
            return visits
        }
        val near = reads(10)
        assertTrue(near > 0)
        assertEquals(near, reads(1000))
    }
}
