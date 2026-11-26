package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A box's rounded uprights carried by a draft of its flat sides: a round about the pull between two drafted sides
 * drafts with them, a cone still meeting both smoothly. At height z each section is the rounded rectangle drawn in by
 * `z tan α`, its rounds `r − z tan α`, an area quadratic in z that Simpson's rule integrates exactly.
 */
class DraftedRoundsTest {
    private val angle = 5 * PI / 180

    private val rounded: Body = box(40.0, 30.0, 20.0).let { box ->
        val uprights = box.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        Blends.fillet(box, uprights, 3.0, "f").orThrow()
    }

    private val sides = rounded.faces.filter { (it.surface as? Plane)?.frame?.z?.z == 0.0 }.map { it.name }.toSet()

    private fun area(inset: Double) = (40 - 2 * inset) * (30 - 2 * inset) - (4 - PI) * (3 - inset) * (3 - inset)

    private val expected = (area(0.0) + 4 * area(10 * tan(angle)) + area(20 * tan(angle))) / 6 * 20

    @Test
    fun draftingTheFlatSidesCarriesTheRoundsBetweenThem() {
        assertEquals(4, sides.size)
        val drafted = Shells.draft(rounded, sides, angle, Frame.WORLD).orThrow()
        assertNear(expected, checkedProperties(drafted).volume, 1e-12)
        assertEquals(4, drafted.faces.count { it.surface is Cone }, "each round a cone")
        // Picking the rounds too drafts them alike.
        val walls = rounded.faces.map { it.name }.toSet() - FaceName("box.top") - FaceName("box.bottom")
        assertNear(expected, checkedProperties(Shells.draft(rounded, walls, angle, Frame.WORLD).orThrow()).volume, 1e-12)
    }

    @Test
    fun aRoundBesideASideLeftAsItWasIsStillRefused() {
        val one = sides.sorted().take(1).toSet()
        val failed = assertIs<Outcome.Failed>(Shells.draft(rounded, one, angle, Frame.WORLD))
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, failed.failure.kind)
        assertTrue("smoothly" in failed.failure.message, failed.failure.message)
    }
}
