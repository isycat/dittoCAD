package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A fillet along a rib whose flat edge runs out smoothly over a round shaft ends on the shaft, and takes nothing off it. */
class FilletEndingOnAShaftTest {
    @Test
    fun aFilletEndsOnTheShaftItsRibRunsOutOver() {
        val rib = ribOverAShaft()
        assertEndsOnTheShaft(rib, Blends.filletMade(rib, listOf(edgeAt(rib, 0.0)), 1.4, "round").orThrow())
    }

    /** With the other side's fillet there first, one that fits the flat it leaves ends on the shaft too. */
    @Test
    fun aFilletBesideAnotherOnTheRibEndsOnTheShaft() {
        val far = filletedOnTheFarSide()
        assertEndsOnTheShaft(far, Blends.filletMade(far, listOf(edgeAt(far, 0.0)), 1.0, "round").orThrow())
    }

    /** Together they are wider than the rib: refused, saying the largest that fits. */
    @Test
    fun twoFilletsWiderThanTheRibAreRefused() {
        val far = filletedOnTheFarSide()
        val failure = (Blends.filletMade(far, listOf(edgeAt(far, 0.0)), 1.4, "round") as Outcome.Failed).failure
        assertEquals(FailureKind.INVALID_INPUT, failure.kind)
        assertEquals("the two fillets do not fit across the rib between them, 2 mm wide", failure.message)
    }

    private fun filletedOnTheFarSide(): Body =
        ribOverAShaft().let { rib -> Blends.filletMade(rib, listOf(edgeAt(rib, WIDTH)), 0.9, "far").orThrow() }

    private fun assertEndsOnTheShaft(rib: Body, made: Body) {
        assertEquals(emptyList(), BodyCheck.findings(made).map { it.message })
        val had = rib.faces.mapTo(LinkedHashSet()) { it.name }
        val added = made.faces.map { it.name }.filter { it !in had }
        assertEquals(1, added.size, "one new face, the fillet: ${added.map(FaceName::value)}")
        val bitten = made.faces.single { it.name in added }.edges.map { it.midpoint }.filter { insideTheShaft(it) }
        assertTrue(bitten.isEmpty(), "the fillet lies inside the shaft at $bitten")
    }

    private fun insideTheShaft(p: Vec3) = Vec2(p.y, p.z).length < RADIUS - 1e-6

    /** A shaft along x with a rib on it, whose top runs level until it meets the shaft's own top. */
    private fun ribOverAShaft(): Body {
        val shaft = cylinder(RADIUS, 40.0, Frame.fromZ(Vec3(-20.0, 0.0, 0.0), Vec3.X), "shaft")
        val outline = listOf(Vec2(0.0, 0.0), Vec2(30.0, 0.0), Vec2(30.0, RADIUS), Vec2(0.0, RADIUS))
        val rib = Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), WIDTH, "rib").orThrow()
        return Booleans.union(shaft, rib).orThrow()
    }

    private fun edgeAt(rib: Body, x: Double): Edge = rib.edges.single { it.midpoint.distanceTo(Vec3(x, 15.0, RADIUS)) < 1e-6 }

    private companion object {
        const val RADIUS = 16.0
        const val WIDTH = 2.0
    }
}
