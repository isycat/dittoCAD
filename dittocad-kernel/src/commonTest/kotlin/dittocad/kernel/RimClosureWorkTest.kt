package dittocad.kernel

import dittocad.kernel.blend.MadeUpEnds
import dittocad.kernel.blend.keepsCutter
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RimClosureWorkTest {
    private val floor = FaceName("step.side2")
    private val riser = FaceName("step.side3")

    private fun step(height: Double): Body {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(20.0, 2.0), Vec2(10.0, 2.0), Vec2(10.0, 3.0), Vec2(0.0, height))
        return Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 4.0, "step").orThrow()
    }

    private fun withEnd(step: Body): Body {
        val roles = mapOf(floor to FaceName("f"), riser to FaceName("f.low"))
        return step.renamed { roles[it] ?: it }
    }

    private fun ends(stock: Body): MadeUpEnds {
        val side = checkNotNull(stock.faceNamed(riser))
        val picked = checkNotNull(stock.faceNamed(floor)).edges.filter { it in side.edges }
        return MadeUpEnds(stock, listOf(picked.single()), 1.0, "f", Tolerance.DEFAULT)
    }

    @Test
    fun aClosingThatDrawsTheFilletBackStillNeedsTheRimCut() {
        val plate = step(5.0)
        assertNull(ends(plate).cleanClosure(withEnd(plate)))
    }

    @Test
    fun theFloorRunsOnToTheSlopeWithoutClippingTheCutter() {
        fun measured(unrelated: Int): Long {
            val plate = step(1.0)
            val outside = (0 until unrelated).flatMap { i ->
                val frame = Frame(Vec3(30.0 + 3.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", frame).orThrow().faces
            }
            val stock = Body(plate.faces + outside)
            val made = Body(withEnd(plate).faces + outside)
            val closing = ends(stock)
            val cuts = Booleans.runs
            val before = MoveWork.closings
            val closed = assertNotNull(closing.cleanClosure(made))
            val work = MoveWork.closings - before
            assertEquals(cuts, Booleans.runs)
            assertTrue(work > 0)
            assertFalse(closed.keepsCutter(stock, "f"))
            assertEquals(made.faces.size - 1, closed.faces.size)
            assertEquals(emptyList(), BodyCheck.findingsSince(closed, listOf(stock), Tolerance.DEFAULT))
            assertEquals(150.0 + unrelated, closed.properties.volume, Tolerance.DEFAULT.linear)
            return work
        }
        assertEquals(measured(10), measured(1_000))
    }
}
