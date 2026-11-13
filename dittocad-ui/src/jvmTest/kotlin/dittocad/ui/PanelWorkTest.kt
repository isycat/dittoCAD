package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An edit of one volume, as each frame of a drag, composes nothing of what the panels say about another that shares
 * nothing with it (counted, never timed): a face of the one picked, the other made taller ten times, the inspector
 * shows the face as it was.
 */
@OptIn(ExperimentalTestApi::class)
class PanelWorkTest {
    @Test
    fun editingAnotherVolumeComposesNothingOfTheInspector() = uiTest {
        val (withFirst, first) = Part().adding("first", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"))
        val (part, second) = withFirst.adding(
            "second",
            ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("60 mm", "0 mm", "0 mm")),
        )
        val session = Session(part, "two apart")
        session.view.select(session.scene.faces.first { makerOf(it.face.name) == first })
        setContent { App(Workspace(session)) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        assertTrue(PanelWork.inspector > 0, "the first's face is shown")
        val before = PanelWork.inspector
        PanelWork.by.clear()
        repeat(10) { step ->
            session.update(second) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${11 + step} mm")) }
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        println("PROBE ${PanelWork.by}")
        assertEquals(before, PanelWork.inspector, "the face's own inspector composed again for edits of another volume: ${PanelWork.by}")
        assertEquals(null, PanelWork.by["InspectorContent"], "nor the inspector round it")
    }

    @Test
    fun eachStepOfADragComposesTheRowOfTheFeatureItChangesAlone() = uiTest {
        var part = Part()
        val blocks = (0 until 6).map { i ->
            val block =
                ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("${i * 30} mm", "0 mm", "0 mm"))
            val (next, id) = part.adding("block $i", block)
            part = next
            id
        }
        val session = Session(part, "blocks")
        session.view.select(session.scene.faces.first { makerOf(it.face.name) == blocks[2] && it.face.name.value.endsWith("top") })
        setContent { App(Workspace(session)) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        PanelWork.by.clear()
        repeat(STEPS) {
            assertTrue(session.dragPickedFace(0.2))
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        // Of six volumes' rows, the one whose face moves; its tree row, and the part's.
        assertEquals(STEPS, PanelWork.by["VolumeRow"], "rows composed: ${PanelWork.by}")
        assertTrue((PanelWork.by["TreeRow"] ?: 0) <= 2 * STEPS, "tree rows composed: ${PanelWork.by}")
    }

    @Test
    fun aDragHeldAsOneGestureComposesOnlyWhatEachStepChanges() = uiTest {
        var part = Part()
        // Elements beside the volumes, as an imported assembly lists them.
        repeat(3) { part = part.addingElement("group $it").first }
        val blocks = (0 until 6).map { i ->
            val block =
                ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("${i * 30} mm", "0 mm", "0 mm"))
            val (next, id) = part.adding("block $i", block)
            part = next
            id
        }
        val session = Session(part, "blocks")
        session.view.select(session.scene.faces.first { makerOf(it.face.name) == blocks[2] && it.face.name.value.endsWith("top") })
        setContent { App(Workspace(session)) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        // One edit first, so that undoing has words to say, as it has during most drags.
        assertTrue(session.dragPickedFace(0.2))
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        session.beginGesture()
        PanelWork.by.clear()
        repeat(STEPS) {
            assertTrue(session.dragPickedFace(0.2))
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        session.endGesture()
        // The title bar's undo words, the action bar's actions, the part's and elements' rows and the list say the same at
        // every step; the moved volume's row, its tree row and the inspector of its face are all that change.
        listOf("DittoTitleBar", "PartActions", "PartRow", "ScopeRows", "ElementRow").forEach {
            assertEquals(null, PanelWork.by[it], "$it composed: ${PanelWork.by}")
        }
        assertEquals(STEPS, PanelWork.by["VolumeRow"], "rows composed: ${PanelWork.by}")
        assertEquals(STEPS, PanelWork.by["TreeRow"], "tree rows composed: ${PanelWork.by}")
        assertEquals(STEPS, PanelWork.by["InspectorContent"], "inspectors composed: ${PanelWork.by}")
    }

    @Test
    fun turningTheViewOrHoveringFacesComposesNoPanel() = uiTest {
        var part = Part()
        repeat(6) { i ->
            val block =
                ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("${i * 30} mm", "0 mm", "0 mm"))
            part = part.adding("block $i", block).first
        }
        val session = Session(part, "blocks")
        session.view.select(session.scene.faces.first())
        // Made as the app makes it, outside the composition.
        val workspace = Workspace(session)
        setContent { App(workspace) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        val camera = session.view.camera
        val faces = session.scene.faces.take(STEPS)
        PanelWork.by.clear()
        repeat(STEPS) { step ->
            session.view.camera = camera.orbited(ORBIT * (step + 1), 0.0)
            session.view.pointer = Offset(100f + 10 * step, 100f)
            session.view.pointing = Selection.Faces(listOf(faces[step]))
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        assertEquals(emptyMap(), PanelWork.by.toMap(), "composed while the view turned and the pointer moved")
    }

    private companion object {
        const val ORBIT = 0.02
        const val STEPS = 10
    }
}
