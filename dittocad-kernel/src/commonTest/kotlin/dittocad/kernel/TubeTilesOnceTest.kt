package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A face round a torus's tube is worked out of its tiles, and a tile is never tiled again: a face whose edge strays off
 * the torus, as a straight chord across a fillet's corner taken for its rim on the way of a delete, reads as going
 * round the tube, and so did each of its tiles, tiled again some two thousand deep until the stack ran out.
 */
class TubeTilesOnceTest {
    @Test
    fun aTileOfAFaceRoundTheTubeIsNeverTiledAgain() {
        val torus = Torus(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 5.0, 1.0)
        val (a, b) = 3 * PI / 4 to 5 * PI / 4
        val at = { u: Double, v: Double -> Vec3((5.0 + cos(v)) * cos(u), (5.0 + cos(v)) * sin(u), sin(v)) }
        val (topA, topB, footA, footB) = listOf(at(a, PI / 2), at(b, PI / 2), at(a, 0.0), at(b, 0.0)).map(::Vertex)
        val meridian = { u: Double -> Circle(Frame(Vec3(5.0 * cos(u), 5.0 * sin(u), 0.0), Vec3(cos(u), sin(u), 0.0), Vec3.Z), 1.0) }
        val top = Circle(Frame(Vec3(0.0, 0.0, 1.0), Vec3.X, Vec3.Y), 5.0)
        val chord = Line(footA.position, footB.position - footA.position)
        val loop = Loop(
            listOf(
                Coedge(Edge(meridian(a), 0.0, PI / 2, footA, topA), false),
                Coedge(Edge(chord, 0.0, 1.0, footA, footB), true),
                Coedge(Edge(meridian(b), 0.0, PI / 2, footB, topB), true),
                Coedge(Edge(top, a, b, topA, topB), false),
            ),
        )
        val face = Face(torus, true, listOf(loop), FaceName("rim"))
        assertTrue(face.tiled, "the chord off the torus reads as going round the tube")
        assertTrue(face.tiles.none { it.tiled }, "no tile is tiled again")
        face.bounds
    }
}
