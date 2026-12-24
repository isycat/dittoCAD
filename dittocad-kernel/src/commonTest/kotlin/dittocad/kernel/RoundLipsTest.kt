package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundLips
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RoundLipsTest {
    private val fit = Tolerance.DEFAULT
    private val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val sweep = PI / 4

    private fun rim(): Body {
        val foot = Vec2(3.0, 0.0)
        val path = ProfileLoop.Path(
            foot,
            listOf(
                Segment.LineTo(Vec2(8.0, 0.0)),
                Segment.LineTo(Vec2(8.0, 5.0)),
                Segment.LineTo(Vec2(3.25, 5.0)),
                Segment.ArcTo(Vec2(3.0, 4.75), Vec2(3.25, 4.75), true),
                Segment.LineTo(foot),
            ),
        )
        return Solids.revolve(Profile(path), side, axis, sweep, "rim").orThrow()
    }

    @Test
    fun theEndOfTheOpeningStopsOnTheInsetPlaneBeyondTheConsumedRound() {
        val part = rim()
        val slot = part.faces.single { !it.forward && it.surface is Cylinder }
        val outline = Profile.polygon(listOf(Vec2(2.75, 0.5), Vec2(3.4, 0.5), Vec2(3.4, 4.75), Vec2(2.75, 4.75)))
        val cavity = Solids.revolve(outline, side, axis, sweep, "opening").orThrow()
        assertSame(cavity, RoundLips(0.125, fit, part::facesOn).trim(slot, cavity))
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val lips = RoundLips(0.5, fit) { group.facesOn(it).also { seen++ } }
            val cut = assertNotNull(lips.trim(slot, cavity))
            assertNear(4.5, cut.bounds.max.z)
            assertNear(sweep * (3.4 * 3.4 - 2.75 * 2.75) * 2.0, checkedProperties(cut).volume)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
