package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** A drag snaps the number its handle sets to whole steps, a fillet's radius as much as a block's height. */
class HandleStepsTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding("round", BlendFeature(listOf(EdgeReference(FaceReference("F1.top"), FaceReference("F1.side0"))), "10 mm"))
            .first,
        "fillet",
    )

    private fun radius() = (session.part.feature(FeatureId("F2")).definition as BlendFeature).size

    @Test
    fun aFilletsFaceDraggedSetsItsRadiusOnAStep() {
        session.view.select(session.view.shown.faces.first { it.face.name.value.startsWith("F2") })
        val (maker, handles) = checkNotNull(handlesShown(session))
        val handle = handles.single()
        val rate = (handle.moves as Moves.Numbers).terms.first().perMillimetre
        assertNotEquals(1.0, rate, 1e-9, "the face moves slower than its radius grows, as on her fillet")
        session.dragTo(maker, checkNotNull(handle.drag(steppedLength(handle, handle.length + DRAGGED, STEP))))
        val written = radius().removeSuffix(" mm").toDouble()
        assertEquals(10.0 + stepped(rate * DRAGGED, STEP), written, 1e-9, "the radius moves by whole steps: ${radius()}")
        assertEquals(Math.round(written / STEP) * STEP, written, 1e-9)
    }

    @Test
    fun aBlocksTopStepsAsItsHeight() {
        session.view.select(session.view.shown.faces.first { it.face.name.value == "F1.bottom" })
        val handle = checkNotNull(handlesShown(session)).second.first()
        assertEquals(handle.length + 1.2, steppedLength(handle, handle.length + DRAGGED, STEP), 1e-9)
    }

    private companion object {
        const val DRAGGED = 1.234
        const val STEP = 0.1
    }
}
