package dittocad.kernel.blend

import dittocad.kernel.Alone
import dittocad.kernel.box
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counted allocation-scale checks proving turnsAt and tangentChains allocate independently
 * of unrelated faces in the body, and StripProjection.spaces scales linearly.
 */
@Alone
class BlendRestScaleJvmTest {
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

    private fun withUnrelatedBoxes(part: Body, count: Int): Body {
        val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3(40.0 + 2.0 * i, 0.0, 0.0), "other$i") }
        return Body(part.faces + others.flatMap { it.faces })
    }

    private fun measureBytes(warmUp: Int = WARM_UP, work: () -> Unit): Long {
        repeat(warmUp) { work() }
        val start = threads.currentThreadAllocatedBytes
        work()
        return threads.currentThreadAllocatedBytes - start
    }

    @Test
    fun turnsAtAndTangentChainsAllocateIndependentlyOfUnrelatedFaces() {
        val plate = roundedPlate()
        val top = plate.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
        val seed = top.loops.single().coedges.first().edge
        val corner = seed.startVertex
        val small = withUnrelatedBoxes(plate, 2)
        val large = withUnrelatedBoxes(plate, 170)
        var smallChain = emptyList<Edge>()
        var largeChain = emptyList<Edge>()
        val smallBytes = measureBytes {
            small.turnsAt(corner)
            smallChain = tangentChains(small, listOf(seed))
        }
        val largeBytes = measureBytes {
            large.turnsAt(corner)
            largeChain = tangentChains(large, listOf(seed))
        }
        assertEquals(smallChain, largeChain)
        assertTrue(
            largeBytes <= smallBytes * 2,
            "turnsAt+tangentChains allocated $largeBytes bytes on 1020 extra faces vs $smallBytes on 12 extra faces",
        )
    }

    @Test
    fun stripProjectionSpacesAllocatesLinearly() {
        val projection = StripProjection(Vec3.ZERO, Vec3.X, Tolerance.DEFAULT)
        val boxes = List(SCALE) { i -> (i * 4.0) to (i * 4.0 + 2.0) }
        val indices = boxes.indices.toList()
        val selected = setOf(SCALE / 2)
        var spanCount = 0
        val bytes = measureBytes { spanCount = projection.spaces(boxes, indices, selected) { boxes[it] }.size }
        assertEquals(1, spanCount)
        val each = bytes / SCALE
        assertTrue(each <= MOST_SPACE_BYTES, "StripProjection.spaces allocated $each bytes per box across $SCALE boxes")
    }

    private companion object {
        const val WARM_UP = 5
        const val SCALE = 1_000
        const val MOST_SPACE_BYTES = 800L
    }
}
