package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A turned tube whose outer wall folds back on itself: up the cone from (10, 4) to (8, 10), back down to (8.4, 8), and
 * up again to (9.4, 11), so the first and last cones cross along the ring at r = 8.5333, height 8.4, inside both, with
 * no edge passing through a face, as the beer bottle's neck bead is written (decision 21). The body check finds the
 * ring; a move of a face of the loop is refused naming it; the same tube without the fold has no finding.
 */
class ShellCrossingItselfInARingTest {
    private fun tube(vararg outer: Vec2): Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(2.0, 0.0),
                (listOf(Vec2(10.0, 0.0)) + outer + listOf(Vec2(2.0, 11.0), Vec2(2.0, 0.0))).map { Segment.LineTo(it) },
            ),
        ),
        Frame.WORLD,
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "t",
    ).orThrow()

    private val folded = tube(Vec2(10.0, 4.0), Vec2(8.0, 10.0), Vec2(8.4, 8.0), Vec2(9.4, 11.0))

    @Test
    fun theBodyCheckFindsTheRing() {
        val found = BodyCheck.findings(folded).single()
        assertTrue("passes through itself" in found.message, found.message)
        assertEquals(listOf(FaceName("t.side2"), FaceName("t.side4")), found.faces)
        val at = assertNotNull(found.at, "the finding has a point")
        assertEquals(CROSSING_RADIUS, hypot(at.x, at.z), 1e-9)
        assertEquals(CROSSING_HEIGHT, at.y, 1e-9)
    }

    @Test
    fun aMoveOfAFaceOfTheLoopIsRefusedNamingTheCrossing() {
        val loop = listOf("t.side2", "t.side3", "t.side4").map(::FaceName)
        for (face in loop) {
            for (by in listOf(0.05, -0.05)) {
                val failed = assertIs<Outcome.Failed>(Shells.moveFace(folded, face, by), "$face $by").failure
                assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, failed.kind, "$face $by")
                assertTrue("crosses itself" in failed.message, "$face $by: ${failed.message}")
                assertEquals(loop.toSet(), failed.faces.toSet(), "$face $by: the loop's faces lit")
                val onRing = failed.at.all { abs(hypot(it.x, it.z) - CROSSING_RADIUS) <= 1e-9 && abs(it.y - CROSSING_HEIGHT) <= 1e-9 }
                assertTrue(failed.at.isNotEmpty() && onRing, "$face $by: ${failed.at}")
            }
        }
    }

    @Test
    fun theTubeWithoutTheFoldHasNoFinding() {
        assertEquals(emptyList(), BodyCheck.findings(tube(Vec2(10.0, 4.0), Vec2(9.4, 11.0))).map { it.message })
    }

    private companion object {
        /** Where the cone from (10, 4) to (8, 10) crosses the one from (8.4, 8) to (9.4, 11): r = 10 - (y - 4) / 3 = 8.4 + (y - 8) / 3. */
        const val CROSSING_HEIGHT = 8.4
        const val CROSSING_RADIUS = 10.0 - (CROSSING_HEIGHT - 4.0) / 3.0
    }
}
