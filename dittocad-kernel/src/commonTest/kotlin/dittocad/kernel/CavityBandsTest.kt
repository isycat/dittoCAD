package dittocad.kernel

import dittocad.kernel.construct.CavityBands
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.frustum
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.edgesMeeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CavityBandsTest {
    private val fit = Tolerance(linear = 2 * LOOSEST_FIT)
    private val wall = assertNotNull(
        frustum(Cone(Frame.WORLD, 4.0, 1.0), Vec2(4.0, 0.0), Vec2(8.0, 4.0), Tolerance.DEFAULT),
    )

    private fun strip(a: Vec3, b: Vec3): Body {
        val frame = Frame(a, (b - a).normalized(), Vec3.Y)
        return Solids.box(Vec3(a.distanceTo(b), 1.0, 1.0), "strip", frame).orThrow()
    }

    private val start = Vec3(5.0 + LOOSEST_FIT, 0.0, 1.0)
    private val end = Vec3(7.0 + fit.linear, 0.0, 3.0)

    @Test
    fun aStraightSeamStaysOnTheTaperAtBothEnds() {
        val part = strip(start, end)
        assertTrue(CavityBands(part, fit).needsSourceFit(wall))
        assertFalse(CavityBands(part, Tolerance.DEFAULT).needsSourceFit(wall))
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + 2.0 * it), "far$it").faces }
            val core = Body(part.faces + far)
            var seen = 0
            val bands = CavityBands(core, fit) { bounds, margin ->
                core.edgesMeeting(bounds, margin).also { seen += it.size }
            }
            assertTrue(bands.needsSourceFit(wall))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun theEndsOfAChordCanLieOnTheConeWhileItsMiddleCutsAcrossIt() {
        val chord = strip(start, Vec3(-end.x, 0.0, end.z))
        assertFalse(CavityBands(chord, fit).needsSourceFit(wall))
    }
}
