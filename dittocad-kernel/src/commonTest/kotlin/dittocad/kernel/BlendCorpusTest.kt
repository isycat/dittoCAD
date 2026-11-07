package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Chamfer and fillet cases, each with its right answer worked out by hand, after another app's oracle and kernel-case
 * corpora (MIT OR Apache-2.0; re-expressed here, no files copied). A case the kernel cannot do yet asserts the exact
 * reason it refuses, so the day it works this test fails and the case moves to the passing group.
 */
class BlendCorpusTest {
    private fun block(height: Double = 20.0) = box(40.0, 30.0, height, name = "box")

    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    private fun volume(outcome: Outcome<Body>): Double {
        val body = outcome.orThrow()
        assertTrue(BodyCheck.findings(body).isEmpty(), "invalid result: ${BodyCheck.findings(body)}")
        return MassProperties.of(body).volume
    }

    private fun assertRefused(outcome: Outcome<Body>, reason: String) {
        val failed =
            assertIs<Outcome.Failed>(outcome, "this case now works: move it to the passing cases with its answer")
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, failed.failure.kind, failed.failure.message)
        assertTrue(reason in failed.failure.message, "refused for another reason: ${failed.failure.message}")
    }

    @Test
    fun oneTopEdgeChamfered() {
        val body = block()
        assertNear(
            24000.0 - 2.0 * 2.0 / 2 * 40.0,
            volume(Blends.chamfer(body, edge(body, "box.top", "box.side0"), 2.0, "c")),
        )
    }

    @Test
    fun fourTopEdgesChamferedMeetInMitredCorners() {
        val body = block()
        val edges = (0..3).flatMap { edge(body, "box.top", "box.side$it") }
        val expected = 40.0 * 30.0 * 18.0 + (2400.0 - 280.0 + 32.0 / 3.0)
        assertNear(
            expected,
            volume(Blends.chamfer(body, edges, 2.0, "c")),
            what = "∫ (40 - 2u)(30 - 2u) du over the top 2 mm",
        )
    }

    @Test
    fun oneEdgeFilleted() {
        val body = block()
        val removed = 9.0 * (1 - PI / 4) * 40.0
        assertNear(24000.0 - removed, volume(Blends.fillet(body, edge(body, "box.top", "box.side0"), 3.0, "f")))
    }

    @Test
    fun aFilletKeepsItsEdgeWhenTheBodyItIsOnChanges() {
        for (height in listOf(20.0, 35.0, 8.0)) {
            val body = block(height)
            val removed = 9.0 * (1 - PI / 4) * 40.0
            assertNear(
                40.0 * 30.0 * height - removed,
                volume(Blends.fillet(body, edge(body, "box.top", "box.side0"), 3.0, "f")),
            )
        }
    }

    @Test
    fun aFilletFollowsBothPiecesOfAnEdgeANotchSplit() {
        val notched = Booleans.subtract(block(), box(6.0, 8.0, 8.0, Vec3(17.0, -1.0, 15.0), "notch")).orThrow()
        val pieces = edge(notched, "box.top", "box.side0")
        assertEquals(2, pieces.size, "the notch splits the edge in two")
        val before = MassProperties.of(notched).volume
        val removed = 9.0 * (1 - PI / 4) * (40.0 - 6.0)
        assertNear(before - removed, volume(Blends.fillet(notched, pieces, 3.0, "f")))
    }

    @Test
    fun twoFilletsMeetingAtACornerAreRefusedWithTheMissingIntersection() {
        val body = block()
        val edges = edge(body, "box.top", "box.side0") + edge(body, "box.top", "box.side1")
        assertRefused(Blends.fillet(body, edges, 3.0, "f"), "axes are not parallel")
    }

    @Test
    fun aConcaveEdgeIsRefused() {
        val stepped = Booleans.union(block(), box(20.0, 30.0, 10.0, Vec3(0.0, 0.0, 20.0), "step")).orThrow()
        val concave = stepped.edges.filter { edge ->
            val users = stepped.faces.filter { edge in it.edges }
            users.size == 2 &&
                users.any { FaceName("box.top") in it.origins } &&
                users.any { FaceName("step.side1") in it.origins }
        }
        assertEquals(1, concave.size)
        assertRefused(Blends.fillet(stepped, concave, 2.0, "f"), "concave")
    }

    @Test
    fun aCurvedEdgeIsRefused() {
        val disc = cylinder(10.0, 5.0)
        val rim = edge(disc, "cylinder.top", "cylinder.side0")
        assertRefused(Blends.chamfer(disc, rim, 1.0, "c"), "only straight edges")
    }
}
