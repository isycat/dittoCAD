package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A horn-shaped prism: a quarter disc of radius 10 less the half disc of radius 5 on its edge, so the small round
 * folds back on the large one at its tip and on the flat side at its root, the solid thinning to nothing along both:
 * knife edges, as a bottle's neck bead has (decision 12). A move of a face there that is not built yet is refused as
 * that, with the edge lit; moves that build still do, and faces away from the knife edges say what they always said.
 */
class KnifeEdgeMoveTest {
    private val horn = Solids.extrude(
        Profile(
            ProfileLoop.Path(
                Vec2(10.0, 0.0),
                listOf(
                    Segment.ArcTo(Vec2(0.0, 10.0), Vec2(0.0, 0.0), true),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                    Segment.ArcTo(Vec2(10.0, 0.0), Vec2(5.0, 0.0), false),
                ),
            ),
        ),
        Frame.WORLD,
        10.0,
        "horn",
    ).orThrow()

    @Test
    fun aFaceMovedOutAtAKnifeEdgeIsRefusedAsThatWithTheEdgeLit() {
        // The large round, the flat side and the small round, each meeting another in a knife edge.
        for ((face, other) in listOf("horn.side0" to "horn.side2", "horn.side1" to "horn.side2", "horn.side2" to "horn.side0")) {
            val failed = assertIs<Outcome.Failed>(Shells.moveFace(horn, FaceName(face), 0.05), face).failure
            assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, failed.kind, face)
            assertTrue("knife edge" in failed.message, "$face: ${failed.message}")
            val lit = FaceName(face) in failed.faces && FaceName(other) in failed.faces
            assertTrue(lit, "$face: the faces either side lit, ${failed.faces}")
            // The points lit lie along the knife edges: at the tip, x = 10, or the root, x = 0, on the line y = 0.
            val onKnives = failed.at.all { abs(it.y) <= 1e-9 && (abs(it.x - 10.0) <= 1e-9 || abs(it.x) <= 1e-9) }
            assertTrue(failed.at.isNotEmpty() && onKnives, "$face: ${failed.at}")
        }
    }

    @Test
    fun movesThatBuildStillDoAndFacesAwayFromTheKnifeSayWhatTheyDid() {
        for (face in listOf("horn.side0", "horn.side2")) assertIs<Outcome.Done<*>>(Shells.moveFace(horn, FaceName(face), -0.05), face)
        for (face in listOf("horn.top", "horn.bottom")) assertIs<Outcome.Done<*>>(Shells.moveFace(horn, FaceName(face), 0.05), face)
    }
}
