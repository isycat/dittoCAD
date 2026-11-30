package dittocad.ui

import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.OrderStep
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A box cut in two by a construction plane, then the cut undone: the plane takes no place in the order again. Listed by
 * an order made while it cut, as the elements panel lists the part before its new evaluation arrives, every row is
 * still listed once, so no two rows share a key (the plane-split window check's undo).
 */
class SplitUndoRowsTest {
    @Test
    fun aPlaneThatCutNoLongerIsListedOnceByAnOrderMadeWhileItCut() {
        val part = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first
            .adding("middle", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "10 mm")))).first
        val session = Session(part, "split")
        val workspace = Workspace(session)
        session.view.select(rowsOf(session.part.features.map { Selection.Feature(it.id) }))
        check(workspace.runCommand(Commands.CUT))
        session.applyTool()
        assertEquals(2, session.evaluation.bodies.size, "the box in two")
        val whileCut = session.evaluation.order.map(OrderStep::Apply)
        session.undo()
        val rows = session.part.rowsAt(null, session.part.appliedAt(null, whileCut), session.rowsInside())
        assertEquals(rows.distinct(), rows, "each row once")
        assertEquals(session.part.features.map { Selection.Feature(it.id) }.toSet(), rows.toSet(), "the box and the plane")
        val keys = session.listRows(emptyMap(), emptyMap(), emptyMap()).map { it.key }
        assertEquals(keys.distinct(), keys, "no two rows share a key")
    }
}
