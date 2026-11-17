package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A block's upright edge rounded, the round and the two edges along which it runs on from the sides written as
 * B-splines, as a file writes them (Wabeco "25 - Boitier", Enlèv. mat.-Extru.19.face282, refused as "offsetting a smooth
 * edge along a BSplineCurve is not built yet", then as "an edge's offset misses its corners' offsets"). The top and
 * the bottom move, the round's edges staying where they lie, their corners sliding along them: the round and a side
 * lie within the tolerance of each other a long way either side of the edge they touch along, so the corner is placed
 * on that edge.
 */
class FiledUprightRoundTest {
    @Test
    fun theTopAndBottomOfABlockWhoseUprightRoundAFileWroteMoveAsTheBlockMadeAfresh() = movesAsMadeAfresh(filed(across = false))

    /**
     * The same with the circle the round is written on quartered across the round's middle, a knot written twice there
     * that the round runs on smoothly through: where the top meets it is one curve, not two that each end at the knot.
     */
    @Test
    fun aRoundWrittenInTwoQuartersOfACircleMovesAsOne() = movesAsMadeAfresh(filed(across = true))

    /** [filed] as written, its top and bottom each moved each way matched by the block made afresh, by volume. */
    private fun movesAsMadeAfresh(filed: Body) {
        assertEquals(1, filed.faces.count { it.surface is BSplineSurface }, "the round, written as a B-spline")
        assertEquals(2, filed.edges.count { it.curve is BSplineCurve }, "the round's edges along the sides, written as B-splines")
        assertNear(volume(HEIGHT), checkedProperties(filed).volume, 1e-9, "the block as filed:")
        listOf(true, false).forEach { top ->
            val face = filed.faces.filter {
                it.surface is Plane
            }.let { flat -> if (top) flat.maxBy { it.bounds.max.z } else flat.minBy { it.bounds.min.z } }
            listOf(0.5, -0.5, 0.05, -0.05, 0.005).forEach { distance ->
                val moved = Shells.moveFace(filed, face.name, distance).orThrow()
                assertNear(
                    volume(HEIGHT + distance),
                    checkedProperties(moved).volume,
                    1e-9,
                    "${if (top) "top" else "bottom"} moved $distance:",
                )
            }
        }
    }

    /** The block's volume [height] tall: its foot less what the round takes off the corner, times the height. */
    private fun volume(height: Double): Double = (WIDTH * DEPTH - RADIUS * RADIUS * (1.0 - PI / 4.0)) * height

    /** The block with its upright round written as a B-spline, the knot of a quarter of its circle [across] the round's middle or not. */
    private fun filed(across: Boolean): Body {
        val block = box(WIDTH, DEPTH, HEIGHT)
        val upright = block.edges.first { (it.curve.derivative(it.start) cross Vec3.Z).length == 0.0 }
        val rounded = Blends.fillet(block, listOf(upright), RADIUS, "u").orThrow()
        val round = rounded.faces.single { it.surface is Cylinder }
        val written = round.edges.filter { edge ->
            rounded.faces.count { edge in it.edges && it.surface is Plane } == 1 &&
                edge.curve.period == null
        }
            .filter { (it.curve.derivative(it.start) cross Vec3.Z).length == 0.0 }
            .associateWith { edge ->
                val (from, to) = edge.curve.point(edge.start) to edge.curve.point(edge.end)
                Edge(BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(from, to)), 0.0, 1.0, edge.startVertex, edge.endVertex)
            }
        val cylinder = round.surface as Cylinder
        // Its seam set opposite the round's middle quarters the circle there; an eighth of a turn round, the round is one quarter.
        val middle = round.edges.map { it.midpoint }.reduce(Vec3::plus) / round.edges.size.toDouble()
        val out = (middle - cylinder.frame.origin).let { it - Vec3.Z * (it dot Vec3.Z) }
        val turned = cylinder.frame.origin + Vec3.Z * (middle.z - cylinder.frame.origin.z) + (out + (Vec3.Z cross out)) * (1.0 / sqrt(2.0))
        val near = if (across) middle else turned
        return Body(
            rounded.faces.map { face ->
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(written[it.edge] ?: it.edge, it.forward) }) }
                val surface = if (face === round) cylinder.written(near, -HEIGHT, 2.0 * HEIGHT, true) else face.surface
                Face(surface, face.forward, loops, face.name)
            },
        )
    }

    private companion object {
        const val WIDTH = 40.0
        const val DEPTH = 30.0
        const val HEIGHT = 20.0
        const val RADIUS = 4.0
    }
}
