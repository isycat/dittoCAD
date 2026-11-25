package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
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
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A face whose edge lies a little off its surface, as a file's do, meshed: its boundary points are welded to the edge's
 * without a key and a list made for each of the 27 cells about each point (a twelfth of meshing MiniSB's solids,
 * 2026-11-20). Counted in the bytes meshing makes beyond those of the same face with its edge on the surface.
 */
@Alone
class WeldWorkJvmTest {
    private class Made(val bytes: Long, val points: Int)

    private fun meshed(off: Double): Made {
        val net = (0 until SIDE_POINTS).map { i -> (0 until SIDE_POINTS).map { j -> Vec3(i * SPACING, j * SPACING, 0.0) } }
        val knots = List(SIDE_POINTS) { 0.0 } + List(SIDE_POINTS) { 1.0 }
        val patch = BSplineSurface(SIDE_POINTS - 1, SIDE_POINTS - 1, knots, knots, net)
        val rim = Circle(Frame(Vec3(MIDDLE, MIDDLE, off), Vec3.X, Vec3.Y), RADIUS)
        val corner = Vertex(rim.point(0.0))
        val loop = Loop(listOf(Coedge(Edge(rim, 0.0, 2 * PI, corner, corner), true)))
        val face = Face(patch, true, listOf(loop), FaceName("patch"))
        val tessellator = Tessellator(chordTolerance = CHORD)
        repeat(WARM_UP) { tessellator.mesh(Body(listOf(face))) }
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val start = threads.currentThreadAllocatedBytes
        val mesh = tessellator.mesh(Body(listOf(face))).orThrow()
        return Made(threads.currentThreadAllocatedBytes - start, mesh.edges.sumOf { it.points.size })
    }

    @Test
    fun aFacesBoundaryIsWeldedToItsEdgeWithoutMakingKeysForEachPoint() {
        val on = meshed(0.0)
        val off = meshed(OFF)
        val each = (off.bytes - on.bytes) / off.points
        assertTrue(each < MOST_BYTES, "welding took $each bytes a boundary point of ${off.points}")
    }

    private companion object {
        const val SIDE_POINTS = 4
        const val SPACING = 10.0
        const val MIDDLE = 15.0
        const val RADIUS = 12.0
        const val CHORD = 0.0005
        const val OFF = 1e-6
        const val WARM_UP = 3

        /** Bytes a boundary point its edge lies off the surface costs: 3,600 as each weld made its keys and lists. */
        const val MOST_BYTES = 2_500L
    }
}
