package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A parameter is locked unless it is made drivable: a drag never changes a locked one, nor leaves its link; a drivable
 * one changes as a size it gives is dragged.
 */
@OptIn(ExperimentalTestApi::class)
class ParameterLockTest {
    private fun block() = Part().withParameter("t", "10 mm")
        .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "t")).first

    private fun Session.top(): FaceKey = scene.faces.first { makerOf(it.face.name).value == "F1" && it.face.name.value == "F1.top" }

    private fun Session.distance() = (part.feature(FeatureId("F1")).definition as ExtrudeFeature).distance

    @Test
    fun aNewParameterIsLocked() {
        val session = Session(block(), "locked")
        assertEquals(false, session.part.parameters.single().drivable)
        assertEquals(setOf("t"), session.lockedParameters())
    }

    @Test
    fun aSizeALockedParameterGivesShowsItsLockedArrowAndItsFaceDragKeepsTheParameter() {
        val session = Session(block(), "locked")
        session.view.select(Selection.Feature(FeatureId("F1")))
        val shown = handlesShown(session)?.second.orEmpty()
        assertEquals("t", shown.single { it.name == HandleName.DISTANCE }.locked, "the arrow shows, marked locked by t")
        session.view.select(session.top())
        handlesShown(session)?.let { (key, handles) ->
            val handle = handles.first()
            assertEquals(null, handle.drag(handle.length + 3.0), "a locked handle drags nothing")
            handle.drag(handle.length + 3.0)?.let { session.dragTo(key, it) }
        }
        assertEquals("10 mm", session.part.parameters.single().expression, "the locked parameter as it was")
        assertEquals("t", session.distance(), "the block still reads it")
    }

    @Test
    fun aDrivableParameterChangesAsTheSizeItGivesIsDragged() {
        val session = Session(block(), "drivable")
        session.setParameterDrivable(ParameterScope.OfPart(session.active), "t", true)
        assertEquals(emptySet(), session.lockedParameters())
        session.view.select(session.top())
        val (key, handles) = assertNotNull(handlesShown(session))
        val handle = handles.first()
        session.dragTo(key, checkNotNull(handle.drag(handle.length + 3.0)))
        assertEquals("13 mm", session.part.parameters.single().expression)
        assertEquals("t", session.distance())
    }

    @Test
    fun editingALockedParameterItselfStillChangesIt() {
        val session = Session(block(), "locked")
        session.setParameter(ParameterScope.OfPart(session.active), "t", "12 mm")
        assertEquals("12 mm", session.part.parameters.single().expression)
        assertEquals(false, session.part.parameters.single().drivable, "an edit keeps the lock")
    }

    @Test
    fun lockingIsOneUndoStep() {
        val session = Session(block(), "undo")
        session.setParameterDrivable(ParameterScope.OfPart(session.active), "t", true)
        session.undo()
        assertEquals(false, session.part.parameters.single().drivable)
    }

    @Test
    fun aDocumentParameterIsLockedUnlessMadeDrivable() {
        val session = Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "d")).first, "doc")
        session.setParameter(ParameterScope.OfDocument, "d", "10 mm")
        assertEquals(setOf("d"), session.lockedParameters())
        session.setParameterDrivable(ParameterScope.OfDocument, "d", true)
        assertEquals(emptySet(), session.lockedParameters())
    }

    @Test
    fun aValueTypedIntoASizeALockedParameterGivesIsRefusedAndSaid() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val plate = FeatureId("F1")
        val size = drivenSizes(sample.part.feature(plate), sample.evaluation.parameters.inScope, sample.view.camera)
            .first { it.label == SizeField.DISTANCE.label }
        sample.setShownSize(null, plate, size, "30 mm")
        assertEquals("20 mm", sample.part.parameters.first { it.name == "thickness" }.expression)
        assertEquals("thickness", (sample.part.feature(plate).definition as ExtrudeFeature).distance.trim())
        assertEquals("thickness is locked: unlock it to change it here", sample.view.announced?.name)
    }

    /** The buttons that come under the pointer open beside the lock, never moving it from under the click. */
    @Test
    fun aClickOnTheLockInTheInspectorOpensIt() = uiTest {
        val session = Session(block(), "click")
        session.view.select(Selection.Part(session.active))
        setContent { App(Workspace(session)) }
        val lock = onNodeWithTag("$PARAMETER_LOCK:t", useUnmergedTree = true)
        lock.performMouseInput { click(center) }
        waitForIdle()
        assertEquals(true, session.part.parameters.single().drivable, "a click opens the lock")
    }
}
