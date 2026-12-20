package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.area
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Kept
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A face cut only in its outline keeps what was worked out of its holes: how each of their edges is drawn in the
 * surface's parameters, and what each hole takes of the face's area. A plate's top with a hundred holes, cut at one
 * corner, is a hundred holes that did not change: its area is the area it had less the corner, and each step of a drag
 * on the reference rack column, whose wall holds ninety tooth pockets, summed every pocket's outline again (report 381).
 */
class KeptWithEdgesTest {
    private val tolerance = Tolerance.DEFAULT

    /** A plate 60 by 40 by 10 with six holes of 3 mm radius through it, two rows of three. */
    private fun plate(): Body = (0 until HOLES).fold(box(60.0, 40.0, 10.0)) { body, index ->
        val at = Vec3(10.0 + 20.0 * (index % 3), 10.0 + 20.0 * (index / 3), -5.0)
        Booleans.subtract(body, cylinder(RADIUS, 20.0, Frame(at, Vec3.X, Vec3.Y), "hole$index")).orThrow()
    }

    @Test
    fun aFaceCutInItsOutlineKeepsItsHolesAreasAndTheirEdgesDrawings() {
        val plate = plate()
        assertEquals(emptyList(), BodyCheck.findings(plate, tolerance).map { it.message })
        // A corner cut off, clear of every hole: the top and the foot lose a square of their outlines, no more.
        val corner = box(8.0, 8.0, 20.0, Vec3(56.0, 36.0, -5.0), "corner")
        val before = Kept.given
        val cut = Booleans.subtract(plate, corner).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(cut, tolerance).map { it.message })
        val given = Kept.given - before
        assertTrue(given >= 2L * HOLES, "the holes of the top and of the foot are given again, not summed again: $given")
        val top = cut.faces.single { it.name == FaceName("box.top") }
        assertNear(60.0 * 40.0 - HOLES * PI * RADIUS * RADIUS - 4.0 * 4.0, top.area(), what = "the top less its holes and the corner")
        assertNear(checkedProperties(plate).volume - 4.0 * 4.0 * 10.0, checkedProperties(cut).volume, what = "the plate less the corner")
    }

    private companion object {
        const val HOLES = 6
        const val RADIUS = 3.0
    }
}
