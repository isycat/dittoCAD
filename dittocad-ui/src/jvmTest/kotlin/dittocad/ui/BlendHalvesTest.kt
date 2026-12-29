package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendFork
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
 * A cut that divides a filleted volume forks the fillet in the elements panel (owner, 2026-11-19): a row for each half
 * under the fillet's, linked to its radius, unlinked to a radius of its own that the half's handle and size then set;
 * the fillet's own radius never changed by it, and a half linked again keeps the radius it had.
 */
@OptIn(ExperimentalTestApi::class)
class BlendHalvesTest {
    private val fillet = FeatureId("F2")

    /** A block filleted along one top edge, then a slot cut right through it, across the fillet. */
    private fun session(): Session {
        val (block, b) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val edge = EdgeReference(FaceReference("$b.side0"), FaceReference("$b.top"))
        val slot = ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "40 mm"),
            "-30 mm",
            origin = listOf("18 mm", "-5 mm", "25 mm"),
            operation = Operation.Cut(),
        )
        return Session(block.adding("Fillet", BlendFeature(listOf(edge), "4 mm")).first.adding("slot", slot).first, "halves")
    }

    private fun Session.blend() = part.feature(fillet).definition as BlendFeature

    private fun Session.half(index: Int) = blendHalvesOf(fillet)[index]

    @Test
    fun theFilletForksIntoTwoLinkedHalvesUnderItsRow() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onAllNodes(hasTestTag(HALF_ROW)).assertCountEquals(2)
        onAllNodes(hasTestTag(HALF_LINKED), useUnmergedTree = true).assertCountEquals(2)
        onAllNodes(hasTestTag(HALF_LINKED), useUnmergedTree = true).onFirst().performClick()
        waitForIdle()
        assertEquals(listOf(BlendFork(session.half(0).at, "4 mm", linked = false)), session.blend().forks, "unlinked at the radius it had")
        assertEquals("4 mm", session.blend().size, "the fillet as it was")
        onAllNodes(hasTestTag(HALF_UNLINKED), useUnmergedTree = true).assertCountEquals(1)
        onAllNodes(hasTestTag(HALF_UNLINKED), useUnmergedTree = true).onFirst().performClick()
        waitForIdle()
        onAllNodes(hasTestTag(HALF_LINKED), useUnmergedTree = true).assertCountEquals(2)
        assertTrue(session.blend().forks.all { it.linked }, "linked again, its radius kept: ${session.blend().forks}")
    }

    @Test
    fun anUnlinkedHalfsHandleSetsItsOwnRadiusAndALinkedOnesTheFillets() = uiTest {
        val session = session()
        session.unlinkHalf(session.half(0))
        session.view.select(session.facesOf(session.half(0)))
        Workspace(session).let { made ->
            made.foldPanels()
            setContent { DittoScreen(made) }
        }
        waitForIdle()
        fun typeOnHandle(value: String) {
            onNode(hasTestTag("$DRAG_HANDLE:${HandleName.RADIUS}")).performMouseInput {
                moveTo(center)
                press()
                release()
            }
            waitForIdle()
            val field = typedIn(hasAnyAncestor(hasTestTag(SIZE_EDITOR)) and hasTestTag("$NUMBER_FIELD:${session.view.editingSize}"))
            field.performTextInput(value)
            field.performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
        }
        typeOnHandle("6")
        assertEquals(
            "6 mm",
            session.blend().forks.single().size,
            "the half's own radius: ${session.blend()} editing ${session.view.editingSize}",
        )
        assertEquals("4 mm", session.blend().size, "the fillet's own radius")
        runOnIdle { session.view.select(session.facesOf(session.half(1))) }
        waitForIdle()
        typeOnHandle("3")
        assertEquals("3 mm", session.blend().size, "a linked half sets the fillet's radius")
        assertEquals("6 mm", session.blend().forks.single().size, "the unlinked half keeps its own")
    }

    @Test
    fun draggingAnUnlinkedHalfsFaceChangesOnlyThatHalf() {
        val session = session()
        session.unlinkHalf(session.half(0))
        session.view.select(session.facesOf(session.half(0)).let { Selection.Faces(listOf(it.faces.first())) })
        assertTrue(session.dragPickedFace(1.0), "it drags")
        assertTrue(session.blend().forks.single().size != "4 mm", "the half's radius follows: ${session.blend().forks}")
        assertEquals("4 mm", session.blend().size, "the fillet's own radius stays")
    }
}
