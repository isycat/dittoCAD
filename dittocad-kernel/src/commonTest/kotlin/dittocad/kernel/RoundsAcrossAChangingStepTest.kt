package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val STEP = 20.0
private const val UNBUILT = "whose width changes along it, are not built yet"
private const val NEAR = 1e-9

/**
 * Fillets on both edges of a step whose width changes along it, too large to lie side by side where it is narrow: a
 * straight step that tapers, and a round shaft standing off centre on a wider one. Running the two rounds into each
 * other there is not built yet, and they are refused: made each on its own the concave round was left hanging over a
 * groove the convex one cut under the step's face, between half the narrowest width and the whole of it. Where both have room all along, each is the ordinary round.
 */
class RoundsAcrossAChangingStepTest {
    // The step is 1.45 wide at one end and 0.5 at the other.
    private val tapered: Body = Booleans.union(
        box(5.0, 30.0, STEP, name = "base"),
        Solids.extrude(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(3.55, 0.0), Vec2(4.5, 30.0), Vec2(0.0, 30.0))),
            Frame(Vec3(0.0, 0.0, STEP), Vec3.X, Vec3.Y),
            30.0,
            "upper",
        ).orThrow(),
    ).orThrow()

    // The shoulder is 0.95 wide on one side and 1.95 on the other.
    private val offCentre: Body = Booleans.union(
        cylinder(5.0, STEP, name = "base"),
        cylinder(3.55, 30.0, Frame(Vec3(0.5, 0.0, STEP), Vec3.X, Vec3.Y), "upper"),
    ).orThrow()

    private fun onStep(body: Body): List<Edge> =
        body.edges.filter { abs(it.startVertex.position.z - STEP) < NEAR && abs(it.midpoint.z - STEP) < NEAR }

    // The step's convex edge runs along the base's side, its concave one aslant across the base's top.
    private val taperedEdges = onStep(tapered).let { at ->
        val aslant = { edge: Edge -> (edge.endVertex.position - edge.startVertex.position).let { abs(it.x) > NEAR && abs(it.y) > NEAR } }
        listOf(at.single { abs(it.startVertex.position.x - 5.0) < NEAR && abs(it.endVertex.position.x - 5.0) < NEAR }, at.single(aslant))
    }

    private fun assertOrdinary(body: Body, edges: List<Edge>, radius: Double) {
        val made = Blends.filletMade(body, edges, radius, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertTrue(made.faces.none { it.name.value.startsWith("fillet") && it.surface is Plane }, "no face of a groove")
    }

    private fun assertRefused(body: Body, edges: List<Edge>, radius: Double) {
        val made = Blends.filletMade(body, edges, radius, "fillet")
        assertTrue(made is Outcome.Failed, "$radius: refused, not built with a groove")
    }

    @Test
    fun roundsWithRoomAllAlongATaperingStepAreEachItsOwn() = assertOrdinary(tapered, taperedEdges, 0.2)

    @Test
    fun roundsThatPassEachOtherWhereATaperingStepIsNarrowAreRefused() {
        val made = Blends.filletMade(tapered, taperedEdges, 0.3, "fillet")
        assertTrue((made as Outcome.Failed).failure.message.endsWith(UNBUILT), made.failure.message)
        listOf(0.6, 1.0, 2.0).forEach { assertRefused(tapered, taperedEdges, it) }
    }

    @Test
    fun roundsWithRoomAllRoundAnOffCentreShoulderAreEachItsOwn() = assertOrdinary(offCentre, onStep(offCentre), 0.3)

    @Test
    fun roundsThatPassEachOtherWhereAnOffCentreShoulderIsNarrowAreRefused() {
        val made = Blends.filletMade(offCentre, onStep(offCentre), 0.6, "fillet")
        assertTrue((made as Outcome.Failed).failure.message.endsWith(UNBUILT), made.failure.message)
        listOf(1.0, 2.0).forEach { assertRefused(offCentre, onStep(offCentre), it) }
    }
}
