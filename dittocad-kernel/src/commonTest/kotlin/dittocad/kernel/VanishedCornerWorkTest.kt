package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.FaceVanishing
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class VanishedCornerWorkTest {
    @Test
    fun aKeptDeleteStillHasToFitWithinThePull() {
        val fit = Tolerance.DEFAULT
        val block = box(10.0, 10.0, 10.0)
        val sides = block.edges.filter { it.startVertex.position == Vec3.ZERO || it.endVertex.position == Vec3.ZERO }
        val blank = Blends.fillet(block, sides, 1.0, "round").orThrow()
        val corner = blank.faces.single { it.surface is Sphere }
        val across = block.bounds.size.length
        fun counted(count: Int): Pair<Long, Long> {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + 2.0 * it), "far$it").faces }
            val stock = Body(blank.faces + others)
            fun gone(distance: Double) = FaceVanishing.moved(stock, corner.name, distance, fit) { picked ->
                Rounds.roundOf(stock, picked.name, fit) == null && ChamferMoves.isolatedOf(stock, picked.name, fit) == null
            }
            val before = RoundWork.removals
            val first = assertNotNull(gone(across), "Failed to heal after ${RoundWork.removals - before} removals")
            assertEquals(1L, RoundWork.removals - before)
            assertNull(first.faceCalled(corner.name))
            val cuts = Booleans.runs
            assertNull(gone(0.1))
            val again = assertNotNull(gone(across * 1.5))
            val work = (RoundWork.removals - before) to (Booleans.runs - cuts)
            assertEquals(1L to 0L, work)
            assertSame(others.last(), again.faceCalled(others.last().name))
            val distant = others.toSet()
            val old = Body(first.faces - distant)
            val new = Body(again.faces - distant)
            assertEquals(old.faces.map { it.name }, new.faces.map { it.name })
            assertEquals(checkedProperties(old).volume, checkedProperties(new).volume, fit.linear)
            return work
        }
        assertEquals(counted(10), counted(1_000))
    }
}
