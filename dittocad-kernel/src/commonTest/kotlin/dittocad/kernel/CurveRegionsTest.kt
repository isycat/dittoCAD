package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Drawn
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Regions
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.cut
import dittocad.kernel.construct.reversed
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/** Regions bounded by B-spline curves, as a formula's curve is drawn: their areas and solids exact. */
class CurveRegionsTest {
    private val frame = Frame.WORLD

    // A hump from (30, 0) back to the origin: x = 30 (1 - t), y = 45 t (1 - t), so 225 square millimetres over the x axis.
    private val hump = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(Vec3(30.0, 0.0, 0.0), Vec3(20.0, 15.0, 0.0), Vec3(10.0, 15.0, 0.0), Vec3(0.0, 0.0, 0.0)),
    )

    private fun profiles(corners: List<Vec2>, curves: List<Drawn>): List<Profile> =
        when (val outcome = Regions.of(corners, curves, frame)) {
            is Outcome.Done -> outcome.value.map { it.profile }
            is Outcome.Failed -> fail(outcome.failure.message)
        }

    private fun cutProfiles(corners: List<Vec2>, curves: List<Drawn>): List<Profile> =
        Regions.cut(corners, curves).let { profiles(it.corners, it.curves) }

    private fun volume(profile: Profile, height: Double): Double {
        val body = Solids.extrude(profile, frame, height, "hump").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(body))
        return MassProperties.of(body).volume
    }

    @Test
    fun aCurveAndALineBoundTheAreaBetweenThem() {
        val corners = listOf(Vec2(0.0, 0.0), Vec2(30.0, 0.0))
        val profile = profiles(corners, listOf(Drawn.Line(0, 1), Drawn.Curve(1, 0, hump))).single()
        assertNear(225.0 * 4, volume(profile, 4.0), 1e-9, "the hump's volume")
    }

    @Test
    fun aCurveDrawnTheOtherWayBoundsTheSame() {
        val corners = listOf(Vec2(0.0, 0.0), Vec2(30.0, 0.0))
        val profile = profiles(corners, listOf(Drawn.Line(1, 0), Drawn.Curve(0, 1, hump.reversed()))).single()
        assertNear(225.0 * 4, volume(profile, 4.0), 1e-9, "the hump's volume")
    }

    @Test
    fun aLineEndingOnTheCurveCutsItInTwo() {
        // Halfway along, t = 1/2, the hump is at (15, 45 / 4): a line from below cuts it into halves.
        val corners = listOf(Vec2(0.0, 0.0), Vec2(30.0, 0.0), Vec2(15.0, 0.0), Vec2(15.0, 11.25))
        val halves = cutProfiles(corners, listOf(Drawn.Line(0, 1), Drawn.Curve(1, 0, hump), Drawn.Line(2, 3)))
        assertEquals(2, halves.size)
        halves.forEach { assertNear(112.5 * 2, volume(it, 2.0), 1e-9, "a half's volume") }
    }

    @Test
    fun aLineAcrossTheCurveCutsOffItsCap() {
        // At y = 5 the hump is crossed where 45 t (1 - t) = 5; the cap above runs between those two parameters.
        val corners = listOf(Vec2(0.0, 0.0), Vec2(30.0, 0.0), Vec2(-5.0, 5.0), Vec2(35.0, 5.0))
        val regions = cutProfiles(corners, listOf(Drawn.Line(0, 1), Drawn.Curve(1, 0, hump), Drawn.Line(2, 3)))
        val (first, last) = listOf(-1.0, 1.0).map { (1 + it * sqrt(1 - 4.0 / 9)) / 2 }
        val under = { t: Double -> 30 * (45 * (t * t / 2 - t * t * t / 3) - 5 * t) }
        val cap = under(last) - under(first)
        val volumes = regions.map { volume(it, 1.0) }.sorted()
        assertEquals(2, volumes.size)
        assertNear(cap, volumes[0], 1e-9, "the cap's volume")
        assertNear(225.0 - cap, volumes[1], 1e-9, "the rest's volume")
    }

    @Test
    fun aLineAcrossTheCurveUncutIsNamedWhereItCrosses() {
        val corners = listOf(Vec2(0.0, 0.0), Vec2(30.0, 0.0), Vec2(-5.0, 5.0), Vec2(35.0, 5.0))
        val curves = listOf(Drawn.Line(0, 1), Drawn.Curve(1, 0, hump), Drawn.Line(2, 3))
        val failure = assertIs<Outcome.Failed>(Regions.of(corners, curves, frame)).failure
        assertEquals("two curves of the drawing cross", failure.message)
        val at = failure.at.single()
        assertTrue(abs(at.y - 5.0) <= 1e-9 && listOf(3.8196601125, 26.1803398875).any { abs(at.x - it) <= 1e-9 }, "crossing at $at")
    }
}
