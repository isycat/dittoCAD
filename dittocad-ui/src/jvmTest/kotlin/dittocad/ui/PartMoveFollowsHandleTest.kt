package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepProduct
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.exchange.step.StepUse
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.PartId
import dittocad.model.evaluation.Joining
import dittocad.model.exchange.assemblyOf
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A part of an assembly looked at whole, its move handle dragged: each step takes it exactly as far as the arrow says
 * from where the drag began, never that far again on top of the last step (Support Wabeco, 2026-11-25: the part the
 * view was last opened on flew off faster at every step, turned, and the handle's place broke down).
 */
class PartMoveFollowsHandleTest {
    private val block = StepProduct("block", listOf(StepSolid("block", Solids.box(Vec3(20.0, 10.0, 5.0), "block").orThrow())))

    // Its first use upside down and turned, as Wabeco's plate stands, so the view looked at whole is not the world's.
    private val text = StepExport.writeTree(
        StepProduct(
            "kit",
            uses = listOf(
                StepUse(block, "plate", Frame(Vec3(0.0, 40.0, 300.0), Vec3.Y, -Vec3.X)),
                StepUse(block, "slide", Frame(Vec3(100.0, 0.0, 0.0), Vec3.X, Vec3.Z)),
            ),
        ),
        "2026-11-25T00:00:00",
    )

    private fun session() = Session(checkNotNull(assemblyOf(StepSplit.of(text, "kit"), "kit.step")), "kit").also {
        it.view.enterPart(null)
    }

    /** Drags [part]'s X arrow 10 mm a step, five steps of one drag, checking where the part and its arrow stand after each. */
    private fun dragsExactly(session: Session, part: PartId) {
        session.view.select(Selection.Part(part))
        session.openMove(ToolHandle.MOVE)
        val (key, shown) = checkNotNull(handlesShown(session))
        val arrow = shown.single { it.name == HandleName.LOCATION[0] }
        val placed = Joining.placementOf(session.document, part)
        session.beginGesture()
        for (step in 1..5) {
            session.dragTo(key, checkNotNull(arrow.drag(arrow.length + 10.0 * step)))
            val now = Joining.placementOf(session.document, part)
            val moved = session.view.frame?.let { it.inverse().direction(now.translation - placed.translation) }
                ?: (now.translation - placed.translation)
            val expected = arrow.direction.normalized() * (10.0 * step)
            assertTrue(moved.distanceTo(expected) <= NEAR, "step $step moves it ${10 * step} mm along its arrow, not $moved")
            assertTrue(
                listOf(Vec3.X, Vec3.Y, Vec3.Z).all { now.direction(it).distanceTo(placed.direction(it)) <= NEAR },
                "step $step does not turn it",
            )
            val handle = checkNotNull(handlesShown(session)).second.single { it.name == HandleName.LOCATION[0] }
            assertTrue(handle.at.distanceTo(arrow.at + expected) <= NEAR, "its arrow stands where it was taken: ${handle.at}")
        }
        session.endGesture()
    }

    @Test
    fun thePartTheViewWasOpenedOnMovesAsFarAsItsArrowIsDragged() {
        val session = session()
        dragsExactly(session, session.seenAs)
    }

    @Test
    fun anotherPartMovesAsFarAsItsArrowIsDragged() {
        val session = session()
        dragsExactly(session, session.document.parts.first { it.id != session.seenAs }.id)
    }

    private companion object {
        const val NEAR = 1e-6
    }
}
