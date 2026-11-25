package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SIDE = 10.0
private const val MIDDLE = 5.0
private const val THROUGH = "an edge passes through a face of its own shell"

/**
 * A cube whose top is a tent of four triangles over its middle. With the tent's peak above the top or dented into the
 * cube it is a solid. With the peak pushed down through the floor, the tent's faces pass through the floor along a ring
 * inside it: every face is a region of its plane, every edge used once each way, the shell faces out and encloses a
 * volume, and no face's boundary crosses another, so the check found nothing wrong with it. A delete's audit counts a
 * body the check passes as made: a shell through itself must be found.
 */
class ShellThroughItselfTest {
    private fun tented(peak: Double): Body {
        val points = listOf(
            Vec3(0.0, 0.0, 0.0), Vec3(SIDE, 0.0, 0.0), Vec3(SIDE, SIDE, 0.0), Vec3(0.0, SIDE, 0.0),
            Vec3(0.0, 0.0, SIDE), Vec3(SIDE, 0.0, SIDE), Vec3(SIDE, SIDE, SIDE), Vec3(0.0, SIDE, SIDE), Vec3(MIDDLE, MIDDLE, peak),
        )
        // Each face's corners run round its outward side.
        val rings = listOf(
            listOf(0, 3, 2, 1),
            listOf(0, 1, 5, 4), listOf(1, 2, 6, 5), listOf(2, 3, 7, 6), listOf(3, 0, 4, 7),
            listOf(4, 5, 8), listOf(5, 6, 8), listOf(6, 7, 8), listOf(7, 4, 8),
        )
        val vertices = points.map(::Vertex)
        val edges = HashMap<Pair<Int, Int>, Edge>()
        val edge = { a: Int, b: Int ->
            val (low, high) = minOf(a, b) to maxOf(a, b)
            edges.getOrPut(low to high) { Edge(Line(points[low], points[high] - points[low]), 0.0, 1.0, vertices[low], vertices[high]) }
        }
        return Body(
            rings.mapIndexed { index, ring ->
                val next = { i: Int -> ring[(i + 1) % ring.size] }
                val normal = ring.indices.fold(Vec3.ZERO) { sum, i -> sum + (points[ring[i]] cross points[next(i)]) }.normalized()
                val x = (points[ring[1]] - points[ring[0]]).normalized()
                val loop = Loop(ring.indices.map { i -> edge(ring[i], next(i)).let { Coedge(it, it.startVertex === vertices[ring[i]]) } })
                Face(Plane(Frame(points[ring[0]], x, normal cross x)), true, listOf(loop), FaceName("face$index"))
            },
        )
    }

    private fun through(body: Body) = BodyCheck.findings(body).filter { THROUGH in it.message }

    @Test
    fun aTentAboveOrDentedIntoTheCubeIsASolid() {
        listOf(SIDE + 2.0, MIDDLE).forEach { peak ->
            val body = tented(peak)
            assertEquals(emptyList(), BodyCheck.findings(body), "peak at $peak")
            assertTrue(MassProperties.of(body).volume > 0.0)
        }
    }

    @Test
    fun aTentFoldedDownThroughTheFloorIsFound() {
        val found = through(tented(-MIDDLE))
        assertEquals(1, found.size, "${BodyCheck.findings(tented(-MIDDLE))}")
        assertTrue(found.single().faces.contains(FaceName("face0")), "the floor is passed through: ${found.single().message}")
    }

    /** Two lumps of one solid that overlap, as a file's bearing shield pressed into its ring, are no shell through itself. */
    @Test
    fun lumpsThatOverlapAreNotFound() {
        val box = { size: Double, at: Vec3, name: String -> Solids.box(Vec3(size, size, size), name, Frame(at, Vec3.X, Vec3.Y)).orThrow() }
        val body = Body(box(SIDE, Vec3.ZERO, "a").faces + box(6.0, Vec3(2.0, 2.0, -1.0), "b").faces)
        assertEquals(emptyList(), through(body))
    }
}
