package dittocad.kernel

import dittocad.kernel.construct.RoundTries
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.closedOver
import dittocad.kernel.construct.withRoundTries
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

class ClosingReuseTest {
    private fun box(): Body = Solids.box(Vec3(3.0, 2.0, 1.0), "box").orThrow()

    private fun Body.cap(name: String) =
        RoundTries.ClosingKey(this, setOf(FaceName("box.$name")), emptySet(), emptyMap(), emptyMap(), Tolerance.DEFAULT)

    private fun RoundTries.ClosingKey.refusal() = assertIs<Outcome.Failed>(closedOver())

    @Test
    fun twoRefusedClosingsBothSurviveTheNextValue() {
        listOf(10, 1_000).forEach { count ->
            val other = (1..count).flatMap { index ->
                val at = Frame(Vec3(-2.0 * index, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$index", at).orThrow().faces
            }
            val body = Body(box().faces + other)
            val before = RoundWork.closings
            val (top, bottom) = withRoundTries { body.cap("top").refusal() to body.cap("bottom").refusal() }
            repeat(2) {
                withRoundTries {
                    assertSame(top, body.cap("top").refusal())
                    assertSame(bottom, body.cap("bottom").refusal())
                }
            }
            assertEquals(2L, RoundWork.closings - before)
        }
    }

    @Test
    fun onlyTheSameBodyAndToleranceReuseTheLastEdit() {
        val top = box().cap("top")
        val other = box().cap("top")
        val finer = top.copy(tolerance = Tolerance.DEFAULT.copy(angular = Tolerance.DEFAULT.angular / 2))
        val before = RoundWork.closings
        val first = top.refusal()
        other.refusal()
        assertSame(first, top.refusal())
        finer.refusal()
        top.refusal()
        assertEquals(4L, RoundWork.closings - before)
    }

    @Test
    fun aDroppedEditLeavesTheLastCompleteOneInPlace() {
        val body = box()
        val before = RoundWork.closings
        val first = body.cap("top").refusal()
        assertFailsWith<DroppedException> {
            withRoundTries {
                body.cap("bottom").refusal()
                whileStillWanted({ false }) { body.cap("top").refusal() }
            }
        }
        assertSame(first, body.cap("top").refusal())
        body.cap("bottom").refusal()
        assertEquals(3L, RoundWork.closings - before)
    }
}
