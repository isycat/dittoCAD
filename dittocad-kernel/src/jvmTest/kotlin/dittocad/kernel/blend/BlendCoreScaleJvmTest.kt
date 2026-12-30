package dittocad.kernel.blend

import dittocad.kernel.Alone
import dittocad.kernel.box
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Counted allocation-scale checks proving RimSweep.loops skips unrelated faces in O(chosen) and walk / smoothChains
 * scale linearly with their input size.
 */
@Alone
class BlendCoreScaleJvmTest {
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    private fun roundedPlate(): Body {
        val outline = ProfileLoop.Path(
            Vec2(2.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(8.0, 0.0)),
                Segment.ArcTo(Vec2(10.0, 2.0), Vec2(8.0, 2.0), true),
                Segment.LineTo(Vec2(10.0, 6.0)),
                Segment.ArcTo(Vec2(8.0, 8.0), Vec2(8.0, 6.0), true),
                Segment.LineTo(Vec2(2.0, 8.0)),
                Segment.ArcTo(Vec2(0.0, 6.0), Vec2(2.0, 6.0), true),
                Segment.LineTo(Vec2(0.0, 2.0)),
                Segment.ArcTo(Vec2(2.0, 0.0), Vec2(2.0, 2.0), true),
            ),
        )
        return Solids.extrude(Profile(outline), Frame.WORLD, 3.0, "plate").orThrow()
    }

    private fun rimWedges(plate: Body, radius: Double): List<Wedge> {
        val top = plate.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        return top.loops.single().coedges.map { coedge ->
            val edge = coedge.edge
            val side = plate.facesOn(edge).single { it !== top }
            val p = edge.startVertex.position
            val nTop = top.normalAt(p)
            val nSide = side.normalAt(p)
            Wedge(edge, top, side, (p - nSide * radius) to (p - nTop * radius), radius, p - nSide * radius - nTop * radius)
        }
    }

    private fun withUnrelatedBoxes(part: Body, count: Int): Body {
        val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3(30.0 + 2.0 * i, 0.0, 0.0), "other$i") }
        return Body(part.faces + others.flatMap { it.faces })
    }

    private fun measureBytes(warmUp: Int = WARM_UP, work: () -> Unit): Long {
        repeat(warmUp) { work() }
        val start = threads.currentThreadAllocatedBytes
        work()
        return threads.currentThreadAllocatedBytes - start
    }

    @Test
    fun rimSweepLoopsAllocatesIndependentlyOfUnrelatedFaces() {
        val plate = roundedPlate()
        val wedges = rimWedges(plate, 0.5)
        val small = withUnrelatedBoxes(plate, 2)
        val large = withUnrelatedBoxes(plate, 170)
        var smallLoops = emptyList<List<Coedge>>()
        var largeLoops = emptyList<List<Coedge>>()
        val smallBytes = measureBytes { smallLoops = assertNotNull(RimSweep(small, wedges, "rim", Tolerance.DEFAULT).loops()) }
        val largeBytes = measureBytes { largeLoops = assertNotNull(RimSweep(large, wedges, "rim", Tolerance.DEFAULT).loops()) }
        assertEquals(smallLoops, largeLoops)
        assertTrue(
            largeBytes <= smallBytes * 2,
            "RimSweep.loops allocated $largeBytes bytes on 1020 extra faces vs $smallBytes on 12 extra faces",
        )
    }

    @Test
    fun walkAllocatesLinearlyPerEdge() {
        val vertices = List(SCALE) { i ->
            val a = 2.0 * PI * i / SCALE
            Vertex(Vec3(cos(a) * 10.0, sin(a) * 10.0, 0.0))
        }
        val ordered = List(SCALE) { i -> segment(vertices[i], vertices[(i + 1) % SCALE]) }
        val scrambled = ordered.filterIndexed { i, _ -> i % 2 == 1 }.reversed() +
            ordered.filterIndexed { i, _ -> i % 2 == 0 }
        var size = 0
        val bytes = measureBytes { size = walk(vertices.first(), scrambled).size }
        assertEquals(SCALE, size)
        val each = bytes / SCALE
        assertTrue(each <= MOST_WALK_BYTES, "walk allocated $each bytes per edge across $SCALE edges")
    }

    @Test
    fun smoothChainsAllocatesLinearlyPerWedge() {
        val vertices = List(SCALE + 1) { i -> Vertex(Vec3(2.0 * i, 0.0, 0.0)) }
        val dummy = box(1.0, 1.0, 1.0, Vec3(0.0, 0.0, 10.0), "ref")
        val first = dummy.faces[0]
        val second = dummy.faces[1]
        val wedges = List(SCALE) { i ->
            val center = Vec3(2.0 * i + 1.0, 0.0, 0.0)
            val yAxis = if (i % 2 == 0) Vec3.Y else -Vec3.Y
            val circle = Circle(Frame(center, -Vec3.X, yAxis), 1.0)
            val edge = Edge(circle, 0.0, PI, vertices[i], vertices[i + 1])
            val start = vertices[i].position
            Wedge(edge, first, second, (start + Vec3.Z * 0.2) to (start + yAxis * 0.2), 0.2, start + Vec3.Z * 0.2 + yAxis * 0.2)
        }.reversed()
        var chainSize = 0
        val bytes = measureBytes { chainSize = smoothChains(wedges, Tolerance.DEFAULT).single().size }
        assertEquals(SCALE, chainSize)
        val each = bytes / SCALE
        assertTrue(each <= MOST_CHAIN_BYTES, "smoothChains allocated $each bytes per wedge across $SCALE wedges")
    }

    private companion object {
        const val WARM_UP = 5
        const val SCALE = 1_000
        const val MOST_WALK_BYTES = 1_000L
        const val MOST_CHAIN_BYTES = 1_200L
    }
}
