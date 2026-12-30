package dittocad.kernel

import dittocad.kernel.construct.DraftShapes
import dittocad.kernel.construct.DraftShapesWork
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DraftShapesAndOutlineWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun toolLeavesWallSkipsLocateRayCastsOnKnownBodyAndTargetFaces() {
        val counts = listOf(10, 1000).map { count ->
            val stock = box(10.0, 10.0, 10.0)
            val top = stock.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val body = Body(stock.faces + others)
            val neutral = Frame(Vec3(0.0, 0.0, 10.0), Vec3.Y, Vec3.Z)
            val shapes = DraftShapes(body, setOf(top.name), ANGLE, neutral, fit)
            val tilted = Plane(Frame.fromZ(Vec3(0.0, 0.0, 10.0), Vec3(sin(ANGLE), 0.0, cos(ANGLE))))
            val before = DraftShapesWork.locatesChecked
            assertFalse(shapes.toolLeavesWall(stock, body, tilted to true, out = false))
            DraftShapesWork.locatesChecked - before
        }
        assertEquals(listOf(0L, 0L), counts)
    }

    @Test
    fun toolLeavesWallStillRejectsExposedSyntheticWallAcrossScale() {
        val counts = listOf(10, 1000).map { count ->
            val stock = box(10.0, 10.0, 10.0)
            val top = stock.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val body = Body(stock.faces + others)
            val neutral = Frame(Vec3(0.0, 0.0, 10.0), Vec3.Y, Vec3.Z)
            val shapes = DraftShapes(body, setOf(top.name), ANGLE, neutral, fit)
            val tilted = Plane(Frame.fromZ(Vec3(0.0, 0.0, 10.0), Vec3(sin(ANGLE), 0.0, cos(ANGLE))))
            // A synthetic box inside the block on the active side of tilted has X-faces on no body surface.
            val synthetic = box(4.0, 4.0, 1.0, Vec3(5.0, 3.0, 8.8), "synth")
            val before = DraftShapesWork.locatesChecked
            assertTrue(shapes.toolLeavesWall(synthetic, body, tilted to true, out = false))
            DraftShapesWork.locatesChecked - before
        }
        assertTrue(counts.first() > 0L)
        assertEquals(counts.first(), counts.last())
    }

    private companion object {
        const val ANGLE = 10.0 * PI / 180.0
    }
}
