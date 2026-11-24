package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A solid's check asks of each face only whether its loops bound some area, and a face that plainly does has its area
 * told by a rough sum, not worked out to the last bit: reading a file's solids, the full sums were a fifth of the work.
 * A face that bounds none is still found, by the full sum. The work is counted, whatever else the machine does.
 */
class RoughAreaWorkTest {
    /** A block with one edge rounded, a hole bored through the round at a slant: planes, a cylinder, circles and traced curves. */
    private fun bored(): Body {
        val box = Solids.box(Vec3(30.0, 20.0, 10.0), "b").orThrow()
        val rounded = Blends.fillet(box, Blends.edgesBetween(box, FaceName("b.top"), FaceName("b.side0")), 4.0, "f").orThrow()
        // Bored at a slant into the middle of the round, from outside it: across the round's axis and the block's long side.
        val middle = rounded.faces.single { it.surface is Cylinder }.bounds.center
        val inward = (Vec3(15.0, 10.0, 5.0) - middle).normalized()
        val across = (inward cross Vec3(1.0, 1.0, 0.3)).normalized()
        val drill = Solids.cylinder(1.5, 12.0, "d", Frame(middle - inward * 6.0, across, inward cross across)).orThrow()
        return Booleans.subtract(rounded, drill).orThrow()
    }

    @Test
    fun aFaceThatPlainlyBoundsAnAreaIsNotSummedInFull() {
        val body = bored()
        assertTrue(body.faces.any { face -> face.edges.any { it.curve is IntersectionCurve } }, "the hole's rim is traced")
        val before = CheckWork.areas
        assertEquals(emptyList(), BodyCheck.findings(body), "the bored block")
        assertEquals(0L, CheckWork.areas - before, "faces of ${body.faces.size} whose area was summed in full")
        assertTrue(body.faces.all { it.boundedArea() > 0.0 }, "every face bounds an area by the full sum")
    }

    @Test
    fun aFaceThatBoundsNoAreaIsStillSummedInFullAndFound() {
        val box = Solids.box(Vec3(30.0, 20.0, 10.0), "b").orThrow()
        val rounded = Blends.fillet(box, Blends.edgesBetween(box, FaceName("b.top"), FaceName("b.side0")), 4.0, "f").orThrow()
        val fillet = rounded.faces.single { it.surface is Cylinder }
        // The fillet's arcs run the long way round between the same ends: its boundary goes once round its cylinder.
        val swapped = fillet.edges.filter { it.curve is Circle }.associateWith { arc ->
            Edge(arc.curve, arc.start, arc.end + if (arc.end > arc.start) -2 * PI else 2 * PI, arc.startVertex, arc.endVertex)
        }
        val wrong = Body(
            rounded.faces.map { face ->
                Face(
                    face.surface,
                    face.forward,
                    face.loops.map { loop ->
                        Loop(loop.coedges.map { Coedge(swapped[it.edge] ?: it.edge, it.forward) })
                    },
                    face.name,
                )
            },
        )
        val before = CheckWork.areas
        val findings = BodyCheck.findings(wrong)
        assertTrue(findings.any { fillet.name in it.faces && "bounds no area" in it.message }, "the fillet is found: $findings")
        assertTrue(CheckWork.areas - before >= 1L, "the fillet's area is summed in full")
    }
}
