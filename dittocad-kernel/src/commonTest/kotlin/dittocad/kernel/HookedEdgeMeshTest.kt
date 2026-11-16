package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.parameterPolyline
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val CHORD = 0.02

/** How far past the arc's end the hook runs along its parameter, and how far it carries the curve each way, in mm. */
private const val HOOK_SPAN = 4e-8
private const val HOOK_OUT = 7e-6
private const val HOOK_UP = 1.5e-4

/** More points than an arc ten millimetres across and three straight sides can ask of a mesh this fine. */
private const val FEW = 200

/** No shorter than the arc, whose chords each leave out less than their length by the tolerance. */
private const val ARC_LENGTH = 12.0

/**
 * An arc whose curve runs a tenth of a micron on past its end to the edge's vertex, turning a quarter turn on the way,
 * as a writer hooks a thread's helix onto the corner it missed. The hook bends a million times more than the arc, and
 * the arc, measured where the hook leaves its end, was asked for a million chords (three faces of a thread in a public
 * ventilator file could not be meshed: "needs about 4595221 points on its boundary").
 */
class HookedEdgeMeshTest {
    private fun line(from: Vertex, to: Vertex): Edge =
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }

    private val face: Face = run {
        val (start, end) = Vec3(0.0, 0.0, 0.0) to Vec3(10.0, 0.0, 0.0)
        val out = end + Vec3(1.0, -1.0, 0.0).normalized() * HOOK_OUT
        val hooked = out + Vec3(1.0, 1.0, 0.0).normalized() * HOOK_UP
        val knots = List(3) { 0.0 } + List(2) { 1.0 } + List(3) { 1.0 + HOOK_SPAN }
        val arc = BSplineCurve(2, knots, listOf(start, Vec3(5.0, 5.0, 0.0), end, out, hooked))
        val (a, b) = Vertex(start) to Vertex(hooked)
        val (c, d) = Vertex(Vec3(10.0, -5.0, 0.0)) to Vertex(Vec3(0.0, -5.0, 0.0))
        // Clockwise seen from above: along the arc, down, back and up, on a plane that faces down.
        val loop =
            Loop(
                listOf(
                    Coedge(Edge(arc, 0.0, 1.0 + HOOK_SPAN, a, b), true),
                    Coedge(line(b, c), true),
                    Coedge(line(c, d), true),
                    Coedge(line(d, a), true),
                ),
            )
        Face(Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X)), true, listOf(loop), FaceName("hooked"))
    }

    @Test
    fun anArcWithAHookPastItsEndIsMeshedInAFewChords() {
        val mesh = Tessellator(CHORD).mesh(Body(listOf(face))).orThrow().faces.single()
        assertTrue(mesh.positions.size < FEW, "the face is meshed through ${mesh.positions.size} points")
        val meshed = (mesh.triangles.indices step 3).sumOf { i ->
            val (a, b, c) = (0..2).map { mesh.positions[mesh.triangles[i + it]] }
            ((b - a) cross (c - a)).length / 2.0
        }
        assertTrue(abs(meshed - face.area()) <= ARC_LENGTH * CHORD, "the mesh covers $meshed of the face's ${face.area()}")
    }

    /**
     * The same arc run back from its hook, as the other face along the edge runs it: measured where the hook arrives at
     * the arc's end, not where the arc leaves it, it was asked for thousands of pieces (a pulley in a public library
     * could not be cut: "an edge along a BSplineCurve would be drawn in 18883 pieces").
     */
    @Test
    fun anArcWithAHookIsDrawnInAFewPiecesRunEitherWay() {
        val loop = face.loops.single()
        val back = Loop(loop.coedges.asReversed().map { Coedge(it.edge, !it.forward) })
        val there = loop.parameterPolyline(face.surface).size
        val again = back.parameterPolyline(face.surface).size
        assertTrue(there < FEW && again < FEW, "the loop is drawn through $there points one way and $again the other")
    }
}
