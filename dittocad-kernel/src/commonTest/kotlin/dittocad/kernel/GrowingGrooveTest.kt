package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.GrooveEnds
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GrowingGrooveTest {
    private val fit = Tolerance.DEFAULT

    private fun grooved(radius: Double): Body {
        val section = listOf(Vec2(0.0, 0.0), Vec2(radius, 0.0), Vec2(radius, 16.0 - radius), Vec2(6.0, 10.0), Vec2(0.0, 10.0))
        val solid = Solids.revolve(
            Profile.polygon(section),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "stock",
        ).orThrow()
        val profile = Profile.polygon(listOf(Vec2(8.0, 3.0), Vec2(12.0, 3.0), Vec2(12.0, 6.9), Vec2(8.0, 4.9)))
        val frame = Frame(-Vec3.X * 12.0, Vec3.Y, Vec3.Z)
        val tool = Solids.extrude(profile, frame, 24.0, "cut").orThrow()
        return Booleans.subtract(solid, tool).orThrow()
    }

    private fun same(expected: Body, made: Body) {
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(expected.faces.size, made.faces.size)
        assertEquals(MassProperties.of(expected).volume, MassProperties.of(made).volume, fit.linear)
    }

    private fun bottomRound(body: Body): Body {
        val wall = body.faces.single { it.surface is Cylinder }
        val bottom = wall.edges.single { it.curve is Circle && abs(it.midpoint.z) < fit.linear }
        return Blends.filletMade(body, listOf(bottom), 0.5, "round").orThrow()
    }

    @Test
    fun aGrooveReachesTheBevelAsTheShaftGrows() {
        val before = grooved(10.0)
        val wall = before.faces.single { it.surface is Cylinder }
        val grown = Shells.moveFace(before, wall.name, 0.5).orThrow()
        val expected = grooved(10.5)
        same(expected, grown)
        val rim = grown.faces.single { it.surface is Cone }
        val flank = grown.facesBeside(rim).single { it.surface is Plane && abs(it.normalAt(it.edges.first().midpoint).y) > fit.angular }
        assertEquals(1, flank.edges.count { rim in grown.facesOn(it) })
        assertEquals(wall.loops.size - 1, assertNotNull(grown.faceNamed(wall.name)).loops.size)
        same(bottomRound(expected), bottomRound(grown))
    }

    @Test
    fun theGrooveAndRingStillHaveSeparateLoopsUntilTheyMeet() {
        val before = grooved(10.0)
        val wall = before.faces.single { it.surface is Cylinder }
        val grown = Shells.moveFace(before, wall.name, 0.05).orThrow()
        same(grooved(10.05), grown)
        assertEquals(wall.loops.size, assertNotNull(grown.faceNamed(wall.name)).loops.size)
    }

    @Test
    fun onlyTheFacesOfTheTwoEdgesAreReadToFindTheirWalls() {
        val stock = grooved(10.0)
        val wall = stock.faces.single { it.surface is Cylinder }
        val lip = wall.edges.single { it.curve is Ellipse }
        val rim = wall.edges.single { edge -> edge.curve is Circle && stock.facesOn(edge).any { it.surface is Cone } }
        fun visits(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.faces + others.flatMap { it.faces })
            var read = 0
            val change = GrooveEnds(group, fit).grown(lip, rim) {
                group.facesOn(it).also { faces -> read += faces.size }
            }
            assertNull(change)
            return read
        }
        assertEquals(4, visits(10))
        assertEquals(4, visits(1000))
    }
}
