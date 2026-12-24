package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.construct.boreReach
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SplitBoreTest {
    private val t = 0.5
    private val fit = Tolerance.DEFAULT

    @Test
    fun theSmallEndCoversTheAxialPartOfTheNormalOffset() {
        for (slope in listOf(-2.0, -0.5, 0.0, 0.5, 2.0)) {
            val cone = Cone(Frame.WORLD, 7.0, slope)
            val direction = cone.normal(Vec2(0.0, 0.0))
            assertEquals(-t * direction.z, boreReach(cone, t), fit.linear)
        }
    }

    private fun socket(): Body {
        val section = listOf(Vec2(3.0, -4.0), Vec2(10.0, -4.0), Vec2(10.0, 4.0), Vec2(3.0, 4.0), Vec2(7.0, 0.0))
        val vertical = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val part = Solids.revolve(Profile.polygon(section), frame, vertical, TWO_PI, "body").orThrow()
        val plug = box(10.0, 10.0, 5.0, Vec3(-5.0, -5.0, -5.0), "plug")
        return Booleans.subtract(part, plug).orThrow()
    }

    @Test
    fun theTurnIncludesTheSmallFlatsAtTheSquareCorners() {
        val part = socket()
        val cones = part.faces.filter { it.surface is Cone && it.bounds.min.z < -fit.linear }
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + far)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { edge -> group.facesOn(edge).also { seen++ } }
            val points = cones.flatMap { rims.underCorners(it, it.surface as Cone, t) }
            for (x in listOf(-5.0, 5.0)) {
                for (y in listOf(-5.0, 5.0)) {
                    assertTrue(points.any { it.distanceTo(Vec3(x, y, 0.0)) <= fit.linear })
                }
            }
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
