package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A flat face pulled with the fillet that runs into it, the fillet a B-spline as a file writes one: where the fillet
 * ends on a wall that runs on along the pull, the two meet along the edge they met on, carried. Searching the surfaces
 * for it took the reference door-stop STEP fixture 200,000 cells twice over for each move tried, found nothing, and refused every
 * move of the face; its reach took 23 s to come out as nothing (regression case 402).
 */
class CarriedAlongWallTest {
    /** A block 40 by 30 by 20 with one edge of its top rounded at 5, the round's surface a B-spline. */
    private fun block(): Body = Body(rounded().faces.map { face -> if (face.surface is Cylinder) splined(face) else face })

    /** The block with the kernel's own round, a cylinder. */
    private fun rounded(): Body {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val top = box.faces.single { it.name == FaceName("block.top") }
        return Blends.fillet(box, listOf(top.edges.first()), RADIUS, "round").orThrow()
    }

    /** [face], a quarter of a cylinder between two straight rails, on the same quarter written as a rational B-spline. */
    private fun splined(face: Face): Face {
        val cylinder = face.surface as Cylinder
        val axis = cylinder.frame.z
        val along = { p: Vec3 -> (p - cylinder.frame.origin) dot axis }
        val rails = face.edges.filter { it.curve is Line }
        val spokes = rails.map { rail -> rail.startVertex.position.let { it - cylinder.frame.origin - axis * along(it) } }
        val ends = rails.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map(along)
        val net = listOf(ends.min(), ends.max()).map { t ->
            val centre = cylinder.frame.origin + axis * t
            listOf(centre + spokes[0], centre + spokes[0] + spokes[1], centre + spokes[1])
        }
        val weights = List(2) { listOf(1.0, sqrt(0.5), 1.0) }
        val surface = BSplineSurface(1, 2, listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), net, weights)
        val middle = face.edges.first().midpoint
        val outward = (surface.normal(surface.parameters(middle)) dot face.normalAt(middle)) > 0.0
        return Face(surface, outward, face.loops, face.name)
    }

    @Test
    fun theFaceGoesWithItsFilletAndNoSearchIsMade() {
        val body = block()
        assertEquals(1, body.faces.count { it.surface is BSplineSurface }, "the round as a file writes it")
        val volume = checkedProperties(body).volume
        listOf(2.0, -2.0).forEach { by ->
            val before = TracingWork.cells
            val moved = Shells.moveFace(body, FaceName("block.top"), by).orThrow()
            assertTrue(TracingWork.cells - before <= CELLS, "${TracingWork.cells - before} cells looked at, moved by $by")
            assertNear(volume + 40.0 * 30.0 * by, checkedProperties(moved).volume, 1e-9, "the block that much taller, by $by:")
        }
        val before = TracingWork.cells
        val range = Shells.moveRange(body, FaceName("block.top"))
        assertTrue(TracingWork.cells - before <= CELLS, "${TracingWork.cells - before} cells looked at for its reach")
        // The round is a fillet like the kernel's own: it comes off for the face to go further in and is laid again.
        val own = Shells.moveRange(rounded(), FaceName("block.top")).start
        assertTrue(abs(range.start - own) <= 1e-3, "in as far as with the kernel's own round, ${range.start} beside $own")
        assertEquals(Double.POSITIVE_INFINITY, range.endInclusive, "out without end")
    }

    private companion object {
        const val RADIUS = 5.0

        // A search of a B-spline against a plane looks at thousands of cells where it finds a curve, and 200,000 where it finds none.
        const val CELLS = 100L
    }
}
