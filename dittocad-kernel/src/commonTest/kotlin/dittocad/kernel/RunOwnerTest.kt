package dittocad.kernel

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.Runs
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RunOwnerTest {
    @Test
    fun rankingTheSameFacesInAnotherBodyKeepsTheOriginalChangeLocal() {
        fun work(others: Int): Int {
            val stock = Body(
                (0..others).flatMap { index ->
                    val frame = Frame(Vec3.X * (2.0 * index), Vec3.X, Vec3.Y)
                    Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
                },
            )
            val top = assertNotNull(stock.faceCalled(FaceName("box0.top")))
            val renamed = Face(top, FaceName("lid"))
            val changed = carriedBody(stock, mapOf(top to listOf(renamed)), emptyList())
            val before = candidates(changed, stock)
            val reads = FaceReads.faces
            val another = Body(changed.faces)
            assertEquals(reads, FaceReads.faces)
            assertTrue(another.holds(renamed))
            assertEquals(listOf(renamed), changed.facesSince(stock))
            val after = candidates(changed, stock)
            assertEquals(before, after)
            return after
        }

        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1_000))
    }

    // facesSince tests every face in these runs for membership before counting just the faces it returns.
    private fun candidates(changed: Body, stock: Body): Int {
        val now = assertNotNull((changed.faces as RunFaces).tree)
        return Runs.since(now, stock.ranksHeld.value.runs).sumOf { it.size }
    }
}
