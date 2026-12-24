package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A flat stretch of a chamfer whose edges are rounded, moved out by itself: it runs on smoothly into the chamfer's round
 * stretches at its ends and into a fillet along each side. Those stretches run on into others and cannot follow it, so it
 * goes straight out with a wall on all four sides: the fillets do not go along while walls stand at the ends alone.
 */
class RoundedChamferStretchMoveTest {
    /** The edges at the height [z] along the dip and the rounds beside it. */
    private fun rim(body: Body, z: Double) = body.edges.filter { edge ->
        val points = listOf(edge.start, (edge.start + edge.end) / 2, edge.end).map { edge.curve.point(it) }
        points.all { abs(it.z - z) < 1e-9 && it.y > -3.0 && abs(it.x) < 28.0 + 1e-9 } && abs(edge.midpoint.x) < 27.0
    }

    /**
     * A block with one flat side that runs on into a round and that into a wider one, 2 cut off all round its top edge,
     * and 0.3 fillets along both edges of that chamfer.
     */
    private fun body(): Body {
        // Straight along the bottom of a dip, up round the dip's corners, and over a round either side.
        val outline = ProfileLoop.Path(
            Vec2(-10.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(10.0, 0.0)),
                Segment.ArcTo(Vec2(16.0, 6.0), Vec2(10.0, 6.0), counterclockwise = true),
                Segment.ArcTo(Vec2(28.0, 6.0), Vec2(22.0, 6.0), counterclockwise = false),
                Segment.LineTo(Vec2(28.0, -20.0)),
                Segment.LineTo(Vec2(-28.0, -20.0)),
                Segment.LineTo(Vec2(-28.0, 6.0)),
                Segment.ArcTo(Vec2(-16.0, 6.0), Vec2(-22.0, 6.0), counterclockwise = false),
                Segment.ArcTo(Vec2(-10.0, 0.0), Vec2(-10.0, 6.0), counterclockwise = true),
            ),
        )
        val block = (Solids.extrude(Profile(outline), Frame.WORLD, 10.0, "block") as Outcome.Done).value
        val cut = Blends.chamfer(block, rim(block, 10.0), 2.0, "cut").orThrow()
        return Blends.fillet(cut, rim(cut, 10.0) + rim(cut, 8.0), 0.3, "round").orThrow()
    }

    private fun stretch(body: Body): Face =
        body.faces.first { it.surface is Plane && it.normalAt(it.edges.first().midpoint).let { n -> n.z > 0.1 && n.y > 0.1 } }

    @Test
    fun aFlatStretchGoesStraightOutWithAWallAllRound() {
        val body = body()
        val flat = stretch(body)
        val moved = Shells.moveFace(body, flat.name, 0.5).orThrow()
        val gained = checkedProperties(moved).volume - checkedProperties(body).volume
        assertNear(areaOf(flat) * 0.5, gained, relative = 1e-6, what = "the prism it sweeps")
        assertEquals(body.faces.size + 4, moved.faces.size, "a wall on each of its four sides and nothing else new")
    }

    /** The area of [face], a rectangle: its two sides' lengths multiplied. */
    private fun areaOf(face: Face): Double {
        val sides: List<Vec3> = face.loops.single().coedges.map { it.endVertex.position - it.startVertex.position }
        return sides[0].length * sides[1].length
    }
}
