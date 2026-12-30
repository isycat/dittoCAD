package dittocad.kernel

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.settlingEveryFace
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.BatchFits
import dittocad.kernel.construct.DeMorganShell.cutWallBatch
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.fail

class WallFanWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun aWallBatchReadsEachNearbyVertexOncePerOperand() {
        assertEquals(fans(10), fans(1000))
    }

    private fun fans(count: Int): Long {
        val plate = Solids.box(Vec3(8.0, 4.0, 2.0), "plate").orThrow()
        val slots = listOf(1.0, 5.0).map { x ->
            val frame = Frame(Vec3(x, 1.0, -1.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(1.0, 2.0, 4.0), "slot$x", frame).orThrow()
        }
        val distant = (1..count).flatMap {
            val frame = Frame(Vec3(-4.0 * it, 0.0, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(1.0, 1.0, 1.0), "box$it", frame).orThrow().faces
        }
        val stock = Body(plate.faces + distant)
        val walls = slots.map { it.faces to it }
        val calls = BooleanWork.runs
        val before = BooleanWork.fans
        val result = cutWallBatch(stock, walls, BatchFits(fit), joined = { it }) { _, _ -> fail("Both slots cut together") }
        val reads = BooleanWork.fans - before
        assertEquals(1L, BooleanWork.runs - calls)
        // The two plate faces and eight slot walls have 80 edge ends but just 24 distinct vertices.
        assertEquals(24L, reads)
        for (face in distant) assertSame(face, result.faceCalled(face.name))
        val tool = Body(slots.flatMap { it.faces })
        // A multi-shell result orders its faces by shell traversal, so both cuts use the same stock.
        val whole = settlingEveryFace(BooleanKind.SUBTRACTION, stock, tool).orThrow()
        assertEquals(whole.faces.map { it.name }, result.faces.map { it.name })
        val kept = distant.toSet()
        assertSameShape(Body(whole.faces - kept), Body(result.faces - kept))
        return reads
    }

    private fun assertSameShape(expected: Body, actual: Body) {
        assertEquals(emptyList(), BodyCheck.findings(actual))
        assertEquals(expected.faces.map { it.origins }, actual.faces.map { it.origins })
        fun loops(body: Body) = body.faces.map { face -> face.loops.map { it.coedges.size } }
        assertEquals(loops(expected), loops(actual))
        assertEquals(expected.properties.area, actual.properties.area, fit.linear)
        assertEquals(expected.properties.volume, actual.properties.volume, fit.linear)
        assertEquals(56.0, actual.properties.volume, fit.linear)
        assertEquals(128.0, actual.properties.area, fit.linear)
        assertEquals(0.0, expected.properties.centroid.distanceTo(actual.properties.centroid), fit.linear)
    }
}
