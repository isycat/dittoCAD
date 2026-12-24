package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The run "Select tangent edges" picks over joints a file wrote only roughly smooth: its curves are fitted to where the
 * faces meet, and leave each other a little off in direction. The run goes on over such a joint as over an exact one, but
 * not to end in the inner corner of a notch, where a fillet as wide as the round before it could not end.
 */
class LooseTangentRunTest {
    private val block = box(LONG, LONG, HIGH, Vec3.ZERO, "block")
    private val notched = Booleans.subtract(block, box(LONG, WALL, 3 * HIGH, Vec3(WALL, 0.0, -HIGH), "notch")).orThrow()

    private fun topEdges(body: Body) = body.edges.filter { edge ->
        (0..2).all { edge.curve.point(edge.start + (edge.end - edge.start) * it / 2).z > HIGH - NEAR }
    }

    /** [body] with its upright edge at x = [LONG], y = [y] rounded, and its edges as a file fits them: bowed off their lines by [bow]. */
    private fun rounded(body: Body, y: Double, bow: (Edge) -> Double): Body {
        val upright = body.edges.filter { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.distanceTo(Vec3(LONG, y, it.position.z)) < NEAR }
        }
        return Blends.fillet(body, upright, ROUND, "round").orThrow().refiled { listOf(bowed(it, bow(it))) }
    }

    /** [edge], a line, bowed out sideways by [by] at a quarter and three quarters of it, its corners where they were. */
    private fun bowed(edge: Edge, by: Double): Edge {
        if (edge.curve !is Line || by == 0.0) return edge
        val whole = edge.end - edge.start
        val side = Vec3.Z
        val turns = 2 * PI / whole
        val curve = hermiteThrough(
            { t -> edge.curve.point(edge.start + t) + side * (by * sin(turns * t)) },
            { t -> edge.curve.derivative(edge.start + t) + side * (by * turns * cos(turns * t)) },
            0.0,
            whole,
            FITTED,
        )
        return Edge(curve, 0.0, whole, edge.startVertex, edge.endVertex)
    }

    private fun lengthwise(edge: Edge, y: Double) = listOf(edge.startVertex, edge.endVertex).all { it.position.y in (y - NEAR)..(y + NEAR) }

    /** The run from the round's arc along the top, the top's edge at [y] meeting it [off] in direction. */
    private fun run(body: Body, y: Double, off: Double): List<Edge> {
        val filed = rounded(body, y) { edge ->
            val length = edge.startVertex.position.distanceTo(edge.endVertex.position)
            when {
                lengthwise(edge, y) && edge.midpoint.z > HIGH - NEAR -> off * length / (2 * PI)
                lengthwise(edge, LONG) && edge.midpoint.z < NEAR -> LOOSE
                else -> 0.0
            }
        }
        val arc = topEdges(filed).single { it.curve is Circle }
        return Blends.tangentEdges(filed, listOf(arc))
    }

    @Test
    fun aRunGoesOnOverAJointAsRoughAsTheFile() {
        assertTrue(run(block, 0.0, ROUGH).any { lengthwise(it, 0.0) }, "the joint off by what the file's fit allows")
        assertFalse(run(block, 0.0, CREASE).any { lengthwise(it, 0.0) }, "the joint off by more")
    }

    @Test
    fun aRunStaysAtARoughJointWhereItWouldEndInANotch() {
        assertTrue(run(notched, WALL, 0.0).any { lengthwise(it, WALL) }, "over an exact joint it ends there")
        assertEquals(2, run(notched, WALL, ROUGH).size, "over a rough one it does not")
    }

    private companion object {
        const val LONG = 40.0
        const val HIGH = 20.0
        const val WALL = 10.0
        const val ROUND = 5.0
        const val NEAR = 1e-2

        /** How far the file's loosest edge strays, within the micron it may. */
        const val LOOSE = 5e-4
        const val ROUGH = 1e-5
        const val CREASE = 1e-3
        const val FITTED = 1e-9
    }
}
