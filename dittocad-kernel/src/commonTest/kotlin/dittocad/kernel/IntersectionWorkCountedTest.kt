package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * An intersection asked for as long as it is wanted asks whether it is with every search for a nearest point of a
 * spline on the way, not only before each pair of faces and through each trace: what the asks count is the work done.
 * The collision search's budget for a pair counted only the latter, and the stand-in's pairs went on seconds past it
 * (2026-11-19). Counted, never timed.
 */
class IntersectionWorkCountedTest {
    private val profile = BSplineCurve(
        2,
        listOf(0.0, 0.0, 0.0, 1.0, 2.0, 2.0, 2.0),
        listOf(Vec3(10.0, 0.0, 0.0), Vec3(15.0, 0.0, 5.0), Vec3(15.0, 0.0, 15.0), Vec3(10.0, 0.0, 20.0)),
    )

    private fun cutter() = Solids.box(Vec3(10.0, 8.0, 6.0), "cutter", Frame(Vec3(9.0, -4.0, 7.0), Vec3.X, Vec3.Y)).orThrow()

    @Test
    fun everyNearestSearchedOnTheWayIsAnAsk() {
        val body = barrel(profile)
        val side = body.faces.map { it.surface }.filterIsInstance<BSplineSurface>().single()
        val before = side.searches
        // The searches made between one ask and the next, at most: each search asks as it starts.
        var last = before
        var most = 0L
        val met = Booleans.intersect(body, cutter(), going = {
            most = maxOf(most, side.searches - last)
            last = side.searches
            true
        })
        assertIs<Outcome.Done<*>>(met)
        val searched = side.searches - before
        assertTrue(searched > 0, "the barrel's side searched for nearest points")
        assertTrue(most <= 1, "$most searches of the side between two asks, of $searched")
    }
}
