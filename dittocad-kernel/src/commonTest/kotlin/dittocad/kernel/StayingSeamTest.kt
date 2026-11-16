package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

private const val LONG = 30.0
private const val WIDE = 20.0
private const val HIGH = 10.0
private const val ROUND = 3.0
private const val RISE = 6.0
private const val SEAM_STEPS = 64

/**
 * A block with an upright edge rounded, the round in two halves that meet along an upright seam, as a file writes one
 * (the Wabeco assembly's rotating part: its rim's round in two halves, refused at every move of the face across them).
 * The sloping top moved crosses the seam aslant, and the two halves, which stay, give steps towards where the top meets them no hold
 * along it: the top's corner on the seam is where the top crosses the seam's line, which is where it was.
 */
class StayingSeamTest {
    /**
     * The block, its top sloping up [RISE] along its length from [high] [over] it along its normal, its upright edge at
     * the far high corner rounded.
     */
    private fun rounded(high: Double, over: Double = 0.0): Body {
        val up = over * hypot(LONG, RISE) / LONG
        val side = listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(LONG, high + RISE + up), Vec2(0.0, high + up))
        val block = Solids.extrude(Profile.polygon(side), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), WIDE, "b").orThrow()
        val upright = block.edges.single { edge ->
            listOf(edge.startVertex.position, edge.endVertex.position).all { abs(it.x - LONG) < 1e-9 && abs(it.y + WIDE) < 1e-9 }
        }
        return Blends.fillet(block, listOf(upright), ROUND, "r").orThrow()
    }

    /** [body] with its round in two halves, parted along the upright line through its middle. */
    private fun halved(body: Body): Body {
        val round = body.faces.single { it.surface is Cylinder }
        val axis = (round.surface as Cylinder).frame
        val turn = { p: Vec3 -> (p - axis.origin).let { atan2(it dot axis.y, it dot axis.x) } }
        val middle = turn(round.edges.first { it.curve is Circle }.midpoint)
        val foot = axis.origin + (axis.x * cos(middle) + axis.y * sin(middle)) * ROUND
        val crossed = round.edges.filter { it.curve !is Line }.map { edge ->
            val near = (0..SEAM_STEPS).map { edge.start + (edge.end - edge.start) * it / SEAM_STEPS }
                .minBy { t -> edge.curve.point(t).let { hypot(it.x - foot.x, it.y - foot.y) } }
            edge to (0 until SEAM_STEPS).fold(near) { u, _ ->
                val (p, d) = edge.curve.point(u) to edge.curve.derivative(u)
                u - (Vec3(p.x - foot.x, p.y - foot.y, 0.0) dot d) / (d.x * d.x + d.y * d.y)
            }
        }
        assertEquals(2, crossed.size, "the seam crosses the round's foot and top")
        val parted = crossed.associate { (edge, t) ->
            val middleVertex = Vertex(edge.curve.point(t))
            edge to
                listOf(
                    Edge(edge.curve, edge.start, t, edge.startVertex, middleVertex),
                    Edge(edge.curve, t, edge.end, middleVertex, edge.endVertex),
                )
        }
        val (low, high) = parted.values.map { it.first().endVertex }.sortedBy { it.position.z }
        val seam = Edge(Line(low.position, Vec3.Z), 0.0, high.position.z - low.position.z, low, high)
        val inHalves = { use: Coedge ->
            parted[use.edge]?.let { both -> (if (use.forward) both else both.asReversed()).map { Coedge(it, use.forward) } } ?: listOf(use)
        }
        return Body(
            body.faces.flatMap { face ->
                val loops = face.loops.map { Loop(it.coedges.flatMap(inHalves)) }
                if (face !== round) {
                    listOf(Face(face.surface, face.forward, loops, face.name, face.origins))
                } else {
                    RegionTracer(face.surface, face.forward, Tolerance.DEFAULT).trace(loops.flatMap(Loop::coedges), listOf(seam))
                        .mapIndexed { index, region -> Face(face.surface, face.forward, region, FaceName("${face.name.value}/$index")) }
                }
            },
        ).also { assertEquals(emptyList(), BodyCheck.findings(it), "the halved block is sound") }
    }

    private fun top(body: Body): Face = body.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }

    @Test
    fun aSlopingTopMovedAcrossARoundInTwoHalvesIsTheBlockMadeThatTall() = listOf(0.005, -0.005, 0.5, -0.5).forEach { by ->
        val body = halved(rounded(HIGH))
        val moved = Shells.moveFace(body, top(body).name, by).orThrow()
        assertNear(checkedProperties(rounded(HIGH, by)).volume, checkedProperties(moved).volume, what = "moved $by:")
        assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "every face named as it was")
        assertMovesBack(body, top(body).name, by, moved)
    }
}
