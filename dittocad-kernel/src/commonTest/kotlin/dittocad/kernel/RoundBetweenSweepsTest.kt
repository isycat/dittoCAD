package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoundBetweenSweepsTest {
    private fun arc(a: Vec2, control: Vec2, b: Vec2): Segment {
        val points = listOf(a, control, b).map { Vec3(it.x, it.y, 0.0) }
        return Segment.CurveTo(b, BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), points))
    }

    private val corner = Vec2(8.0, 10.0)
    private val profile = Profile(
        ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(10.0, 0.0)),
                arc(Vec2(10.0, 0.0), Vec2(10.0, 6.0), corner),
                arc(corner, Vec2(4.0, 10.0), Vec2(0.0, 8.0)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        ),
    )

    @Test
    fun twoEndsBetweenTheSameWallsGoBackTogether() {
        val left = Vec2(-5.0, 0.0)
        val right = Vec2(5.0, 0.0)
        val sides = listOf(arc(left, Vec2(0.0, -4.0), right), arc(right, Vec2(0.0, 4.0), left))
        val outline = Profile(ProfileLoop.Path(left, sides))
        fun resize(height: Double, radius: Double): Long {
            val bare = Solids.extrude(outline, Frame.WORLD, height, "lens").orThrow()
            val edges = bare.edges.filter { it.curve is Line }
            fun rounded(size: Double) = Blends.fillet(bare, edges, size, "round").orThrow()
            val part = rounded(0.5).renamed { if ('#' in it.value) FaceName("end" + it.value.substringAfter('#')) else it }
            val rounds = Rounds.withSwept(part, Tolerance.DEFAULT)
            assertEquals(2, rounds.size)
            val sharp = Rounds.Sharp(bare, rounds.map { listOf(it) })
            val before = BlendWork.balls
            val made = sharp.rounded(part, radius, Tolerance.DEFAULT)
            val rolled = BlendWork.balls - before
            assertEquals(part.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet())
            rounds.forEach { round ->
                val end = made.faces.single { it.name == round.face }
                assertNear(radius, (end.surface as Cylinder).radius)
            }
            assertNear(checkedProperties(rounded(radius)).volume, checkedProperties(made).volume)
            return rolled
        }
        val rolls = resize(10.0, 0.45)
        assertTrue(rolls > 0)
        assertEquals(rolls, resize(1000.0, 0.55))
    }

    @Test
    fun aBallBetweenTwoSweptWallsFollowsOneLineAtAnyHeight() {
        fun section(height: Double): Double {
            val part = Solids.extrude(profile, Frame.WORLD, height, "block").orThrow()
            val edge = part.edges.single { e -> part.facesOn(e).all { it.surface is BSplineSurface } }
            val before = TracingWork.bendSearches
            val made = Blends.fillet(part, listOf(edge), 0.9, "round").orThrow()
            assertEquals(0L, TracingWork.bendSearches - before)
            val band = made.faces.single { it.surface is Cylinder }
            assertNear(0.9, (band.surface as Cylinder).radius)
            val rails = band.edges.filter { e -> made.facesOn(e).any { it.surface is BSplineSurface } }
            assertEquals(2, rails.size)
            assertTrue(rails.all { it.curve is Line })
            return checkedProperties(made).volume / height
        }
        assertNear(section(10.0), section(1000.0))
    }
}
