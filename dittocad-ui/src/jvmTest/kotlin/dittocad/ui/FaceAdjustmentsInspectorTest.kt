package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.rotationsHeld
import dittocad.model.evaluation.Names
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Report 672. A face's adjustments stand under a heading that reads as one, "Face adjustments", each a card of its own
 * whose title links its face; the face picked shows them too. Enter on a picked face opens its size to type, as a tap
 * on its handle does, never a message that Edit does not apply.
 */
@OptIn(ExperimentalTestApi::class)
class FaceAdjustmentsInspectorTest {
    private val inItem = hasAnyAncestor(hasTestTag(INSPECTOR_ITEM))
    private val top = FaceReference("F1.top")
    private val side = FaceReference("F1.side0")
    private val turn = FaceRotation(top, RotationAxis.Edge(EdgeReference(top, side)), "10 deg")
    private val lift = FaceLocation(top, listOf("0 mm", "0 mm", "5 mm"))
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
    private val adjusted = block.updating(FeatureId("F1")) { it.copy(faceRotations = listOf(turn), faceLocations = listOf(lift)) }

    private fun Session.face(normal: Vec3): FaceKey = view.shown.faces.first { key ->
        key.face.surface is Plane && key.face.normalAt(key.face.edges.first().startVertex.position).distanceTo(normal) < 0.3
    }

    @Test
    fun theAdjustmentsStandUnderAHeadingEachCardLinkingItsFace() = uiTest {
        val session = Session(adjusted, "block")
        session.view.select(Selection.Feature(FeatureId("F1")))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithTag("$INSPECTOR_SECTION:$FACE_ADJUSTMENTS").assertExists()
        assertEquals(2, onAllNodes(hasTestTag(INSPECTOR_ITEM), useUnmergedTree = true).fetchSemanticsNodes().size)
        onAllNodes(
            hasText(Names.ofFace(session.part, top.value, session.evaluation)) and inItem,
            useUnmergedTree = true,
        )[0].performScrollTo().performClick()
        waitForIdle()
        val picked = assertNotNull(session.view.selection as? Selection.Faces, "the link picks the face")
        assertTrue(picked.faces.single().face.name.value.startsWith("F1.top"), "${picked.faces}")
    }

    @Test
    fun aPickedFaceShowsItsAdjustments() = uiTest {
        val session = Session(adjusted, "block")
        session.view.select(Selection.Faces(listOf(assertNotNull(session.faceKeyOf(top, null)))))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNode(hasText(FACE_ADJUSTMENTS), useUnmergedTree = true).assertExists()
        onAllNodes(hasText(ROTATION_OF), useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(1, it.size) }
        onAllNodes(hasText(LOCATION_OF), useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(1, it.size) }
    }

    @Test
    fun aFaceNotAdjustedShowsNone() = uiTest {
        val session = Session(adjusted, "block")
        session.view.select(Selection.Faces(listOf(session.face(Vec3(0.0, 0.0, -1.0)))))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNode(hasText(FACE_ADJUSTMENTS), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun theAxisIsPickedOnTheModelNeverChosenFromAList() = uiTest {
        val session = Session(adjusted, "block")
        session.view.select(Selection.Feature(FeatureId("F1")))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val axis = Language.spoken.axis()
        onAllNodes(hasTestTag("$SELECT_FIELD:$axis"), useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        onAllNodes(hasText("About"), useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(0, it.size, "never \"About\"") }
        onNode(hasTestTag("$PICK_FIELD:$axis"), useUnmergedTree = true).performScrollTo().performClick()
        waitForIdle()
        assertEquals(FeatureId("F1"), session.view.pickingFace, "a click on the field waits for a pick on the model")
        assertEquals(0, session.view.pickingAxisOf)
        // A straight edge clicked becomes the axis.
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val edge = Blends.edgesBetween(body, FaceName("F1.top"), FaceName("F1.side1")).single()
        session.axisPicked(FeatureId("F1"), 0, Pick.OnEdge(EdgeKey("F1", edge, setOf(FaceName("F1.top"), FaceName("F1.side1")))), null)
        val picked = session.part.featureOrNull(FeatureId("F1"))!!.rotationsHeld.single().about
        assertEquals(RotationAxis.Edge(EdgeReference(FaceReference("F1.side1"), FaceReference("F1.top"))), picked)
        // X, Y and Z, with no place on the model, are buttons under its label.
        waitForIdle()
        assertNull(session.view.pickingFace, "the pick ends the wait")
        onNode(hasText("Y") and hasAnyAncestor(hasTestTag("$CHOICE:"))).performScrollTo().performClick()
        waitForIdle()
        assertEquals(RotationAxis.Principal(Axis.Y), session.part.featureOrNull(FeatureId("F1"))!!.rotationsHeld.single().about)
        // Waiting for a pick, a click on X takes X and ends the wait.
        onNode(hasTestTag("$PICK_FIELD:$axis"), useUnmergedTree = true).performScrollTo().performClick()
        waitForIdle()
        assertEquals(0, session.view.pickingAxisOf)
        // Pressed by its action: the arrow that says there is more below may stand over it.
        onNode(hasText("X") and hasAnyAncestor(hasTestTag("$CHOICE:"))).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(Axis.X, (session.part.featureOrNull(FeatureId("F1"))!!.rotationsHeld.single().about as RotationAxis.Principal).axis)
        assertNull(session.view.pickingFace)
    }

    @Test
    fun anEdgeAxisIsNamedByItsFaces() {
        assertEquals("Edge between F2 bottom and F5 side of \"Shell\"", edgeName("F2 bottom of \"Shell\"", "F5 side of \"Shell\""))
        assertEquals("Edge between F2 bottom of \"A\" and F5 side of \"B\"", edgeName("F2 bottom of \"A\"", "F5 side of \"B\""))
        val session = Session(adjusted, "block")
        assertTrue(turnAxisName(session, turn.about).startsWith("Edge between "), turnAxisName(session, turn.about))
    }

    @Test
    fun enterOnAPickedFaceOpensItsSizeAsATapDoesAndEscapePutsItBack() = uiTest {
        val session = Session(block, "block")
        val workspace = Workspace(session)
        session.view.select(session.face(Vec3.Z))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val before = session.document
        assertTrue(workspace.runKeys("Enter"))
        waitForIdle()
        assertNull(session.view.announced, "no message that Edit does not apply")
        assertNotNull(session.view.editingSize, "the face's size is open to type")
        assertNotNull(session.view.reaching, "and waits for a click on the model, as a tap does")
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertNull(session.view.editingSize, "Escape closes it")
        assertEquals(before, session.document, "having changed nothing")
    }
}
