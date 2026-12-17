package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** The fillets' radius along the block's top and bottom edges. */
private const val ROUND = 3.0

/** The angle the block's side is drafted by: five degrees. */
private const val DRAFT = PI / 36

/**
 * Two sides drafted where fillets run along the block's top and bottom edges, meeting at its sharp upright edges: the
 * fillets ride along, keeping their size, as if the sides had been drafted first and the edges filleted after.
 */
class DraftBesideFilletsTest {
    private fun filleted(body: Body): Body {
        val ends = body.faces.filter { it.name == FaceName("box.top") || it.name == FaceName("box.bottom") }
        return Blends.fillet(body, ends.flatMap { it.edges }, ROUND, "f").orThrow()
    }

    @Test
    fun filletsBesideADraftedSideRideAlongKeepingTheirSize() {
        val side = setOf(FaceName("box.side0"), FaceName("box.side1"))
        val drafted = Shells.draft(filleted(box(40.0, 30.0, 20.0)), side, DRAFT, Frame.WORLD).orThrow()
        val properties = checkedProperties(drafted)
        val first = filleted(Shells.draft(box(40.0, 30.0, 20.0), side, DRAFT, Frame.WORLD).orThrow())
        assertNear(checkedProperties(first).volume, properties.volume, 1e-6, "the sides drafted, beside the block filleted after:")
        val radii = drafted.faces.mapNotNull { (it.surface as? Cylinder)?.radius }
        assertTrue(radii.isNotEmpty() && radii.all { abs(it - ROUND) <= 1e-9 }, "the fillets keep their size: $radii")
    }
}
