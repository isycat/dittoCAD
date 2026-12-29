package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The handle on a fillet's face sets the fillet's radius, the value its inspector sets, however a later feature cut
 * it: dragged, or tapped and typed. One handle, one radius drawn, never a press-pull of the face of its own.
 */
@OptIn(ExperimentalTestApi::class)
class FilletFaceHandleTest {
    /** A block filleted along one top edge, then a slot cut through it all, the fillet's face in two pieces. */
    private fun session(): Session {
        val (block, b) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val edge = EdgeReference(FaceReference("$b.side0"), FaceReference("$b.top"))
        val slot = ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "40 mm"),
            "-30 mm",
            origin = listOf("18 mm", "-5 mm", "25 mm"),
            operation = Operation.Cut(),
        )
        return Session(block.adding("Fillet", BlendFeature(listOf(edge), "4 mm")).first.adding("slot", slot).first, "fillet")
    }

    private fun Session.radius() = (part.feature(FeatureId("F2")).definition as BlendFeature).size

    private fun Session.filletFaces() = scene.faces.filter { it.face.name.value.startsWith("F2[") }

    @Test
    fun eachPieceOfAFilletsFaceHasOneHandleThatDragsTheFilletsRadius() {
        val session = session()
        assertEquals(2, session.filletFaces().size, "the slot cut the fillet's face in two")
        session.filletFaces().forEach { face ->
            session.view.select(Selection.Faces(listOf(face)))
            val (feature, handles) = checkNotNull(handlesShown(session))
            assertEquals(FeatureId("F2"), feature, "the fillet's own")
            assertEquals(listOf(HandleName.RADIUS), handles.map { it.name }, "one handle, the radius")
        }
        session.view.select(Selection.Faces(listOf(session.filletFaces().first())))
        assertTrue(session.dragPickedFace(1.0), "it drags")
        assertTrue(session.radius() != "4 mm", "the fillet's radius follows: ${session.radius()}")
    }

    @Test
    fun aTapOnAFilletsHandleOpensItsRadiusAndTheValueTypedSetsIt() = uiTest {
        val session = session()
        session.view.select(Selection.Faces(listOf(session.filletFaces().first())))
        Workspace(session).let { made ->
            made.foldPanels()
            setContent { DittoScreen(made) }
        }
        waitForIdle()
        onAllNodes(hasTestTag("$DRIVEN_SIZE:$FACE_RADIUS")).assertCountEquals(0)
        onAllNodes(hasTestTag("$DRAG_HANDLE:${HandleName.FACE_MOVE}")).assertCountEquals(0)
        onNode(hasTestTag("$DRAG_HANDLE:${HandleName.RADIUS}")).performMouseInput {
            moveTo(center)
            press()
            release()
        }
        waitForIdle()
        val field = typedIn(hasAnyAncestor(hasTestTag(SIZE_EDITOR)) and hasTestTag("$NUMBER_FIELD:${session.view.editingSize}"))
        field.performTextInput("6")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("6 mm", session.radius(), "the fillet's radius, as its inspector would set it")
    }
}
