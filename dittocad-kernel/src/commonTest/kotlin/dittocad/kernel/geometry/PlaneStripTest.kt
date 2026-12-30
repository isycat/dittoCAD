package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaneStripTest {
    private val plane = Plane(Frame.WORLD)
    private val box = Aabb(Vec3(2.2, -0.1, -0.1), Vec3(2.8, 0.4, 0.1))
    private val margin = box.size.length * SMALLEST_CELL

    private fun sheet(count: Int, heights: List<Double>): BSplineSurface {
        val width = heights.size
        val spans = (0..count).map(Int::toDouble)
        return BSplineSurface(
            1,
            width - 1,
            listOf(spans.first()) + spans + spans.last(),
            List(width) { 0.0 } + List(width) { 1.0 },
            spans.map { x -> heights.mapIndexed { i, z -> Vec3(x, i.toDouble() / heights.lastIndex, z) } },
        )
    }

    @Test
    fun aPlaneAlongTheBorderOfARoundChecksOnlyTheStripsThatCanReachIt() {
        // The same parabola z = v² in the cubic basis exercises the full spatial search.
        val before = TracingWork.cells
        val reference = tracedBranches(plane, sheet(10, listOf(0.0, 0.0, 1.0 / 3.0, 1.0)), box)
        val full = TracingWork.cells - before
        assertTrue(reference.curves.isEmpty())
        val counts = listOf(10, 1000).map { count ->
            val round = sheet(count, listOf(0.0, 0.0, 1.0))
            val cells = TracingWork.cells
            val actual = tracedBranches(plane, round, box)
            assertEquals(reference.curves, actual.curves)
            assertEquals(reference.touching, actual.touching)
            (TracingWork.cells - cells).also { assertTrue(it in 1L until full, "$it of $full") }
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun theWeightedSectionKeepsBothCrossingsInEitherDirection() {
        val raw = sheet(10, listOf(1.0, -1.0, 1.0))
        val round = raw.copy(weights = raw.net.map { listOf(1.0, 2.0, 1.0) })
        for (surface in listOf(round, round.transposed())) {
            val strip = assertNotNull(PlaneStrip.of(plane, surface, listOf(2), margin))
            fun uv(v: Double) = if (surface === round) Vec2(2.5, v) else Vec2(v, 2.5)
            assertFalse(strip.clear(uv(0.0), uv(0.5)))
            assertFalse(strip.clear(uv(0.5), uv(1.0)))
            assertTrue(strip.clear(uv(0.25), uv(0.75)))
            val region = Aabb(box.min, Vec3(2.8, 1.1, 0.1))
            val curves = tracedBranches(plane, surface, region).curves
            assertEquals(2, curves.size)
            val root = (1.0 - 1.0 / sqrt(3.0)) / 2.0
            for (point in listOf(root, 1.0 - root).map { surface.point(uv(it)) }) {
                assertTrue(curves.any { it.point(it.parameter(point)).distanceTo(point) <= Tolerance.DEFAULT.linear })
            }
        }
    }

    @Test
    fun anUnclampedBasisOrAnIntervalPastTheSideKeepsTheSpatialSearch() {
        val raw = sheet(10, listOf(1.0, 1.0, 2.0))
        val unclamped = raw.copy(knotsV = listOf(-1.0, 0.0, 0.0, 1.0, 1.0, 2.0))
        assertNull(PlaneStrip.of(plane, unclamped, listOf(2), margin))
        val strip = assertNotNull(PlaneStrip.of(plane, raw, listOf(2), margin))
        assertFalse(strip.clear(Vec2(2.0, -margin), Vec2(3.0, 0.0)))
        assertFalse(strip.clear(Vec2(2.0, 1.0), Vec2(3.0, 1.0 + margin)))
    }

    @Test
    fun aPlaneTurnedFarFromTheOriginKeepsItsUncertainBorder() {
        val frame = Frame.fromZ(Vec3(1e9, -1e9, 1e9), Vec3(1.0, 2.0, 3.0))
        val face = Plane(frame)
        val raw = sheet(10, listOf(1e-6, 1e-6, 1.0))
        val turned = raw.copy(net = raw.net.map { row -> row.map(frame::toWorld) })
        val low = Vec2(2.0, 0.0)
        val mid = Vec2(2.5, 0.5)
        val high = Vec2(3.0, 1.0)
        val near = assertNotNull(PlaneStrip.of(plane, raw, listOf(2), margin))
        val far = assertNotNull(PlaneStrip.of(face, turned, listOf(2), margin))
        assertTrue(near.clear(low, mid))
        assertTrue(face.signedDistance(turned.point(low)) > margin)
        assertFalse(far.clear(low, mid))
        assertTrue(far.clear(mid, high))
    }

    @Test
    fun anInteriorTouchAndAnAlmostTangentBorderStayInTheSearch() {
        val tangent = sheet(10, listOf(1.0, -1.0, 1.0))
        val border = sheet(10, listOf(0.0, 0.0, 1.0))
        val at = Vec2(2.0, 0.0)
        val middle = Vec2(2.5, 0.5)
        val touch = assertNotNull(PlaneStrip.of(plane, tangent, listOf(2), margin))
        val side = assertNotNull(PlaneStrip.of(Plane(Frame.fromZ(Vec3.Z * margin, Vec3.Z)), border, listOf(2), margin))
        assertFalse(touch.clear(at, middle))
        assertFalse(side.clear(at, middle))
        assertTrue(side.clear(middle, Vec2(3.0, 1.0)))
    }
}
