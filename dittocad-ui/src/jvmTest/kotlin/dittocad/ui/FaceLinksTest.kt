package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.FeatureOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A volume extruded from a picked face, linked to it by how it was made (regression case 134): it follows the face
 * through edits; Unlink, on the volume or on an element holding it, keeps the outline it sweeps and lets the face go.
 */
@OptIn(ExperimentalTestApi::class)
class FaceLinksTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val plate = FeatureId("F1")

    private fun face(body: String, name: String) = sample.scene.faces.first { it.body == body && it.face.name.value.startsWith(name) }

    private fun extruded(): FeatureId {
        sample.view.select(face("F1", "F1.top"))
        assertTrue(workspace.runCommand(SketchCommands.EXTRUDE), "a flat face offers to be extruded")
        sample.typeDepth()
        return (sample.view.selection as Selection.Feature).id
    }

    /** Where the end of [feature]'s extrusion is: its distance handle. */
    private fun endOf(feature: FeatureId) = handlesShownFor(feature).single { it.name == HandleName.DISTANCE }

    private fun handlesShownFor(feature: FeatureId): List<Handle> = handlesOf(
        sample.part.feature(feature),
        sample.evaluation.parameters.inScope,
        sample.evaluation.sketches,
        sample.view.camera.right,
        sample.sweptBy(feature),
    )

    @Test
    fun aPickedFaceIsExtrudedAsANewVolumeLinkedToItAndSelected() {
        val id = extruded()
        val made = sample.part.feature(id)
        assertEquals("extrusion", made.name)
        val profile = assertIs<ProfileDefinition.Face>((made.definition as ExtrudeFeature).profile)
        assertEquals("F1", profile.link.body.value, "on the plate's body")
        assertEquals("F1.top", profile.link.made, "by the face the plate's own top made")
        assertIs<FeatureOutcome.Done>(sample.evaluation.outcomes[id], "it evaluates")
        val end = endOf(id)
        assertTrue(end.at.distanceTo(Vec3(35.0, 20.0, 30.0)) < 1e-6, "its end stands 10 mm over the top's middle: ${end.at}")
        assertEquals(Vec3.Z, end.direction)
        assertTrue(end.drags, "its distance drags")
        assertEquals("the top face of plate", sample.describe(profile.link), "the inspector names it in the part's words, by its side")
    }

    @Test
    fun itFollowsTheFaceAndWaitsWhileItIsGone() {
        val id = extruded()
        sample.setParameter("thickness", "30 mm")
        assertEquals(40.0, endOf(id).at.z, 1e-6, "the top rose 10 mm, and the extrusion with it")
        sample.update(plate) { it.copy(suppressed = true) }
        assertIs<FeatureOutcome.Failed>(sample.evaluation.outcomes[id], "with its face gone, it waits")
        sample.update(plate) { it.copy(suppressed = false) }
        assertIs<FeatureOutcome.Done>(sample.evaluation.outcomes[id], "and holds again when the face is back")
        assertEquals(40.0, endOf(id).at.z, 1e-6)
    }

    @Test
    fun unlinkKeepsTheOutlineItSweepsAndLetsTheFaceGo() {
        val id = extruded()
        assertTrue(Commands.UNLINK in workspace.selectionActions().map { it.id }, "a linked volume offers Unlink")
        assertTrue(workspace.runCommand(Commands.UNLINK))
        assertIs<ProfileDefinition.Frozen>((sample.part.feature(id).definition as ExtrudeFeature).profile)
        assertFalse(sample.isLinked(id))
        assertFalse(Commands.UNLINK in workspace.selectionActions().map { it.id }, "nothing is left to unlink")
        sample.setParameter("thickness", "30 mm")
        assertEquals(30.0, endOf(id).at.z, 1e-6, "it stays where it was as the plate grows")
        sample.undo()
        sample.undo()
        assertTrue(sample.isLinked(id), "one undo each: the link is back")
    }

    @Test
    fun anElementUnlinksWhatItHolds() {
        // The plate and the hole through it in an element: an extrusion of the plate's face goes into the element
        // holding all that makes the face (report 450), there with nothing opened.
        sample.makeElementOf(plate)
        val element = checkNotNull(sample.part.feature(plate).element)
        sample.change(sample.part.updating(FeatureId("F3")) { it.copy(element = element) })
        val id = extruded()
        assertEquals(element, sample.part.feature(id).element, "made in the element holding the face")
        sample.view.enter(null)
        sample.view.select(Selection.Element(element))
        assertTrue(sample.hasLinks(element))
        assertTrue(Commands.UNLINK in workspace.selectionActions().map { it.id }, "an element with a link offers Unlink")
        assertTrue(workspace.runCommand(Commands.UNLINK))
        assertFalse(sample.hasLinks(element))
    }

    @Test
    fun aFaceClickedInTheViewIsExtrudedFromTheActionBarTheRightButtonsMenuOrE() = uiTest {
        setContent { DittoScreen(workspace) }
        val model = onNodeWithContentDescription("model view")
        fun pickTop(button: MouseButton = MouseButton.Primary) {
            model.performMouseInput {
                val at = sample.view.camera.project(Vec3(20.0, 20.0, 20.0), width, height)!!.pixel
                click(Offset(at.x.toFloat(), at.y.toFloat()), button)
            }
            waitForIdle()
        }
        val before = sample.part.features.size
        fun madeOne() {
            assertEquals(before + 1, sample.part.features.size, "one volume more")
            val made = sample.part.features.last().definition as ExtrudeFeature
            assertEquals("F1.top", assertIs<ProfileDefinition.Face>(made.profile).link.made)
            workspace.runCommand(Commands.UNDO)
            waitForIdle()
        }
        pickTop()
        assertTrue((sample.view.selection as Selection.Faces).faces.single().face.name.value.startsWith("F1.top"), "the top is picked")
        onNode(hasContentDescription("Extrude (E)") and hasAnyAncestor(hasTestTag(SELECTION_ACTIONS))).performClick()
        waitForIdle()
        madeOne()
        pickTop(MouseButton.Secondary)
        onNodeWithText("Extrude").performClick()
        waitForIdle()
        madeOne()
        pickTop()
        assertTrue(workspace.runKeys("E"), "E extrudes it")
        madeOne()
    }

    @Test
    fun onlyAFlatFaceOffersToBeExtrudedAndOnlyALinkOffersUnlink() {
        val wall = sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F3.") }
        sample.view.select(wall)
        assertFalse(SketchCommands.EXTRUDE in workspace.selectionActions().map { it.id }, "the hole's round wall is not flat")
        sample.view.select(Selection.Feature(plate))
        assertFalse(SketchCommands.EXTRUDE in workspace.selectionActions().map { it.id }, "a volume is not a face")
        assertFalse(Commands.UNLINK in workspace.selectionActions().map { it.id }, "the plate follows no face")
    }

    @Test
    fun aLinkToAFaceACutMadeIsNamedByTheCutAndTheBodyItIsOn() {
        val link = dittocad.model.evaluation.linkTo(dittocad.model.document.BodyId("F1"), face("F1", "F3.").face.name)
        assertEquals("a face through hole made on plate", sample.describe(link))
    }
}
