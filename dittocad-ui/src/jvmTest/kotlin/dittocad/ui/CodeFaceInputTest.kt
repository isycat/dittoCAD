package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A code feature's face inputs each have a slot in the inspector, bound by a face picked on the model, which it follows. */
@OptIn(ExperimentalTestApi::class)
class CodeFaceInputTest {
    private val pad = """
        val wall by face()
        val pad by volume(box(10.mm, 10.mm, 2.mm).move(0.mm, 0.mm, wall.z))
    """.trimIndent()
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
    private val blockId = block.second
    private val code = block.first.adding("pad", CodeFeature(pad)).second
    private val session = Session(block.first.adding("pad", CodeFeature(pad)).first, "pad")

    private fun padTop() = MassProperties.of(session.evaluation.bodies.getValue(BodyId("$code/pad"))).centroid.z

    @Test
    fun aFacePickedForAnInputPlacesThePadWhichFollowsTheFace() = uiTest {
        session.view.select(Selection.Feature(code))
        setContent { DittoTheme { InspectorContent(session) } }
        assertTrue(onAllNodes(hasTestTag("$FACE_INPUT:wall")).fetchSemanticsNodes().isNotEmpty(), "a slot for wall")
        assertTrue(onAllNodes(hasText("No face is picked")).fetchSemanticsNodes().isNotEmpty(), "unbound, it says so")
        onNodeWithText("Pick a face").performClick()
        waitForIdle()
        assertEquals(code, session.view.pickingFace, "it waits for a face on the model")
        assertEquals("wall", session.view.pickingInput)

        // What the viewport does with the click on the block's top.
        val top = session.evaluation.bodies.getValue(BodyId(blockId.value)).faces.single { it.name == FaceName("F1.top") }
        session.facePicked(code, FaceKey(blockId.value, top))
        session.view.pickingFace = null
        waitForIdle()
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        assertEquals(21.0, padTop(), 1e-6, "the pad on the top, z 20 to 22")
        assertTrue(onAllNodes(hasText("the top face of block")).fetchSemanticsNodes().isNotEmpty(), "the slot names the face")

        session.change(session.part.adding("taller", FaceMoveFeature(FaceReference("F1.top"), "5 mm")).first)
        assertEquals(26.0, padTop(), 1e-6, "the pad follows the top raised to z 25")
        session.undo()
        session.undo()
        assertNull((session.part.feature(code).definition as CodeFeature).inputs["wall"], "one undo takes the pick back")
    }
}
