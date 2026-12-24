package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.CylindricalSteps
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CylindricalStepsTest {
    private val fit = Tolerance.DEFAULT
    private val thickness = 0.5

    private fun step(): Body {
        val foot = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(5.0, 1.0), Vec2(5.0, 6.0), Vec2(0.0, 6.0)))
        val vertical = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val wall = Solids.revolve(foot, frame.copy(x = -Vec3.X), vertical, PI, "wall").orThrow()
        val rise = Profile.polygon(listOf(Vec2(2.0, 0.75), Vec2(7.0, 2.0), Vec2(7.0, 4.0), Vec2(2.0, 4.0)))
        val ledge = Solids.extrude(rise, frame, 6.0, "ledge").orThrow()
        return Booleans.union(wall, ledge).orThrow()
    }

    @Test
    fun theStepEndsOnTheInclinedPlaneOneThicknessIn() {
        val part = step()
        val local = part.faces.filter { it.surface is Cylinder }
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + far)
            val steps = CylindricalSteps(thickness, fit, group)
            var seen = 0
            val joins = steps.joins(local, emptySet()) { edge ->
                group.edgesMeeting(edge.bounds, thickness + fit.linear).also { seen += it.size }
            }
            val fill = assertNotNull(joins).single()
            assertTrue(BodyCheck.findings(fill, fit).isEmpty())
            assertEquals(Containment.INSIDE, fill.locate(Vec3(3.8, -2.85, 1.65), fit))
            assertEquals(Containment.OUTSIDE, fill.locate(Vec3(3.8, -2.85, 1.78), fit))
            assertEquals(Containment.OUTSIDE, fill.locate(Vec3(3.52, -2.64, 1.25), fit))
            assertTrue(assertNotNull(steps.joins(local, emptySet()) { emptyList() }).isEmpty())
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
