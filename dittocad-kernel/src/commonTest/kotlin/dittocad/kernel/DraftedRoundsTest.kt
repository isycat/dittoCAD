package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.creasesSince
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
import kotlin.math.cos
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
     * The rounds beside a side drafted alone lean with it: each keeps its radius and still runs smoothly into both its
     * sides, with no wall between and no edge crossed. Along the leaning edge a round takes off the same corner over a
     * longer way, for the side leans about a line square to the side at the round's other edge.
     */
    @Test
    fun aSideDraftedAloneTakesTheRoundsBesideItAlong() {
        val one = sides.sorted().first()
        val drafted = Shells.draft(rounded, setOf(one), angle, Frame.WORLD).orThrow()
        val length = if (abs((checkNotNull(rounded.faceNamed(one)).surface as Plane).frame.z.x) > HALF) 30.0 else 40.0
        val (r, height) = 3.0 to 20.0
        val sharp = 40.0 * 30.0 * height - length * height * height * tan(angle) / 2
        val corner = (1 - PI / 4) * r * r * height
        val left = sharp - 2 * corner - 2 * corner / cos(angle)
        assertNear(left, checkedProperties(drafted).volume, what = "one side leaning in, its rounds with it")
        assertEquals(rounded.faces.map { it.name }.toSet(), drafted.faces.map { it.name }.toSet(), "the same faces")
        assertEquals(List(4) { r }, drafted.faces.mapNotNull { (it.surface as? Cylinder)?.radius }, "each round its own size")
        assertEquals(0, drafted.creasesSince(rounded).size, "no shallow crease")
    }

    private companion object {
        const val HALF = 0.5
    }
}
