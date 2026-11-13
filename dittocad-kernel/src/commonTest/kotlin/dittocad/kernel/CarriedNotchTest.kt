package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SIDE = 20.0
private const val HIGH = 6.0
private const val CHAMFER = 5.0
private const val REACH = 4.0
private const val END = 1.0
private const val WIDE = 1.8
private const val SEAM_STEPS = 64

/** How far the notch leans off square to the block's side. */
private const val LEAN = PI / 9

/**
 * A notch with a round end cut in from a block's side, down through a chamfer along the side's foot (the Wabeco
 * assembly's graduated ring: its tick marks' walls, the ring's foot chamfered, refused at every move). The end, in two
 * halves as the file holds it, runs smoothly into the first wall, which carries it whole when moved, and the line where
 * its halves meet runs down to the chamfer, which stays. Two pieces of one surface give steps towards a corner no hold
 * across that line: the corner is where the chamfer crosses it, carried. The block is the one cut with the first wall
 * and the end that much along.
 */
class CarriedNotchTest {
    private val along = Vec3(sin(LEAN), cos(LEAN), 0.0)
    private val across = Vec3(-cos(LEAN), sin(LEAN), 0.0)

    /**
     * The block, its foot along y = 0 chamfered [CHAMFER], with the notch cut in from there: its walls [WIDE] apart, its
     * round end [END] round, touching the first wall and crossing the second, the first wall and the end [by] across.
     */
    private fun notched(by: Double = 0.0): Body {
        val block = box(SIDE, SIDE, HIGH, name = "b")
        val foot = block.edges.single { edge ->
            listOf(edge.startVertex.position, edge.endVertex.position).all { abs(it.y) < 1e-9 && abs(it.z) < 1e-9 }
        }
        val chamfered = Blends.chamfer(block, listOf(foot), CHAMFER, "c").orThrow()
        val start = Vec3(SIDE / 2, -END, -HIGH)
        val first = start - across * (WIDE / 2 - by)
        val walls = Solids.box(Vec3(REACH, WIDE - by, 3 * HIGH), "n", Frame(first, along, across)).orThrow()
        val end = cylinder(END, 3 * HIGH, Frame.WORLD.copy(origin = first + across * END + along * REACH), "e")
        return Booleans.subtract(Booleans.subtract(chamfered, walls).orThrow(), end).orThrow()
    }

    /**
     * [body] with its round end in two halves, as a file holds it, parted along the upright line through the end's middle
     * (the ring's ticks: each end two halves of one cylinder). Each edge the line crosses is parted where it does.
     */
    private fun halved(body: Body): Body {
        val end = body.faces.single { it.surface is Cylinder }
        val axis = (end.surface as Cylinder).frame
        val turn = { p: Vec3 -> (p - axis.origin).let { atan2(it dot axis.y, it dot axis.x) } }
        // The middle of the end's top arc: the end runs round from one wall to the other through it.
        val middle = turn(end.edges.single { it.curve is Circle }.midpoint)
        val foot = axis.origin + (axis.x * cos(middle) + axis.y * sin(middle)) * END
        val crossed = end.edges.mapNotNull { edge ->
            val at = (0..SEAM_STEPS).map { edge.start + (edge.end - edge.start) * it / SEAM_STEPS }
                .minBy { t -> edge.curve.point(t).let { hypot(it.x - foot.x, it.y - foot.y) } }
            val t = (0 until SEAM_STEPS).fold(at) { u, _ ->
                val (p, d) = edge.curve.point(u) to edge.curve.derivative(u)
                val gap = Vec3(p.x - foot.x, p.y - foot.y, 0.0)
                u - (gap dot d) / (d.x * d.x + d.y * d.y)
            }
            (edge to t).takeIf {
                t > edge.start + 1e-9 && t < edge.end - 1e-9 &&
                    hypot(edge.curve.point(t).x - foot.x, edge.curve.point(t).y - foot.y) < 1e-9
            }
        }
        assertEquals(2, crossed.size, "the end's middle line crosses its edges at its top and its foot")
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
                if (face !== end) {
                    listOf(Face(face.surface, face.forward, loops, face.name, face.origins))
                } else {
                    RegionTracer(face.surface, face.forward, Tolerance.DEFAULT).trace(loops.flatMap(Loop::coedges), listOf(seam))
                        .mapIndexed { index, region -> Face(face.surface, face.forward, region, FaceName("${face.name.value}/$index")) }
                }
            },
        ).also { assertEquals(emptyList(), BodyCheck.findings(it), "the halved notch is sound") }
    }

    /** The first wall, the one the end runs smoothly into. */
    private fun wall(body: Body): Face = body.faces.first { face ->
        val at = face.edges.first().midpoint
        face.surface is Plane && face.name.value.startsWith("n.") && abs(face.normalAt(at) dot across) > 1 - 1e-9 &&
            ((at - Vec3(SIDE / 2, 0.0, 0.0)) dot across) < 0.0
    }

    /** The first wall moved out or in, its round end with it; moved half a millimetre into the notch is not asked here. */
    @Test
    fun aNotchsWallMovedCarriesItsRoundEndOverTheChamfer() = listOf(0.005, -0.005, 0.5).forEach { by ->
        val body = halved(notched())
        val wall = wall(body)
        val out = wall.normalAt(wall.edges.first().midpoint) dot across
        val moved = Shells.moveFace(body, wall.name, by).orThrow()
        assertNear(checkedProperties(notched(out * by)).volume, checkedProperties(moved).volume, what = "moved $by:")
        assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "every face named as it was")
        assertEquals(2, moved.faces.count { it.surface is Cylinder }, "the end's halves")
        assertMovesBack(body, wall.name, by, moved)
    }
}
