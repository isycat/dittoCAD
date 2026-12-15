package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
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

    /**
     * A side drafted alone parts from the rounds beside it, which stay: it crosses each where it met it smoothly. Each
     * slice loses the strip the side moves in by, less the two corners of that strip the rounds had already taken.
     */
    @Test
    fun aSideDraftedAloneCrossesTheRoundsBesideIt() {
        val one = sides.sorted().first()
        val drafted = Shells.draft(rounded, setOf(one), angle, Frame.WORLD).orThrow()
        val length = if (abs((checkNotNull(rounded.faceNamed(one)).surface as Plane).frame.z.x) > HALF) 30.0 else 40.0
        val (r, steps) = 3.0 to 2000
        // The corner of a strip [d] wide outside a round of radius r: ∫ r - √(r² - u²) du from r - d to r.
        val corner = { d: Double -> r * d - r * r * PI / 4 + (r - d) / 2 * sqrt(r * r - (r - d) * (r - d)) + r * r / 2 * asin((r - d) / r) }
        val lost = { z: Double -> (z * tan(angle)).let { d -> d * length - 2 * corner(d) } }
        val taken =
            (0..steps).sumOf { i ->
                lost(20.0 * i / steps) * if (i == 0 || i == steps) {
                    1
                } else if (i % 2 == 1) {
                    4
                } else {
                    2
                }
            } * 20.0 / steps / 3
        assertNear(
            checkedProperties(rounded).volume - taken,
            checkedProperties(drafted).volume,
            1e-9,
            "one side leaning in between its rounds",
        )
        assertEquals(4, drafted.faces.count { it.surface is Cylinder }, "the rounds as they were")
    }

    private companion object {
        const val HALF = 0.5
    }
}
