package dittocad.kernel

import dittocad.kernel.construct.CurvedShoulders
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CurvedShouldersTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val tube = Cylinder(Frame(Vec3.ZERO, Vec3.Z, Vec3.X), 3.0)

    private fun guide(): Body {
        val foot = Vec2(0.0, -2.0)
        val path = listOf(
            Segment.ArcTo(Vec2(1.5, -1.5), Vec2(1.5, -4.0), false),
            Segment.LineTo(Vec2(4.0, -1.5)),
            Segment.LineTo(Vec2(4.0, 1.5)),
            Segment.LineTo(Vec2(1.5, 1.5)),
            Segment.ArcTo(Vec2(0.0, 2.0), Vec2(1.5, 4.0), false),
            Segment.LineTo(foot),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(foot, path)), Frame.WORLD, 1.0, "guide").orThrow()
    }

    @Test
    fun anOpeningFollowsTheCylinderAtEachEndAndStopsOnTheTwoRadii() {
        val guide = guide()
        val end = guide.faces.single { it.edges.all { edge -> edge.startVertex.position.z == 0.0 } }
        val shoulders = CurvedShoulders(wall, fit)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(guide.faces + others)
            val around = group.facesBeside(end)
            val cut = assertNotNull(shoulders.tool(Frame.WORLD, tube, "opening", around))
            assertTrue(checkedProperties(cut).volume > 0.0)
            assertNear(3.0, cut.bounds.max.x)
            assertNear(-3.0, cut.bounds.min.z)
            listOf(-1.75, 1.75).forEach { y ->
                assertEquals(Containment.INSIDE, cut.locate(Vec3(0.125, y, -2.75), fit))
                assertEquals(Containment.OUTSIDE, cut.locate(Vec3(2.75, y, -0.125), fit))
            }
            assertEquals(Containment.OUTSIDE, cut.locate(Vec3(0.125, 0.0, -2.25), fit))
            around.size
        }
        assertEquals(listOf(6, 6), counts)
    }
}
