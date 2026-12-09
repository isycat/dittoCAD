package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * A face pulled again edits the adjustment it has, never adding another: an imported solid's face keeps one location,
 * held by the import; a made volume's face sets its maker's size. Each pull is typed into the size Enter opens.
 */
@OptIn(ExperimentalTestApi::class)
class FacePullsEditTheirAdjustmentTest {
    private fun ComposeUiTest.pull(session: Session, normal: Vec3, value: String) {
        val face = session.view.shown.faces.first { key ->
            key.face.surface is Plane && key.face.normalAt(key.face.edges.first().startVertex.position).distanceTo(normal) < 0.3
        }
        session.view.select(Selection.Faces(listOf(face)))
        waitForIdle()
        Workspace(session).runKeys("Enter")
        waitForIdle()
        onNode(isFocused()).performTextReplacement(value)
        onNode(isFocused()).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        session.view.select(Selection.Empty)
        waitForIdle()
    }

    @Test
    fun anImportedFacePulledAgainKeepsOneLocation() = uiTest {
        val box = StepSolid("box", Solids.box(Vec3(40.0, 30.0, 20.0), "box").orThrow())
        val session = Session(StepDocuments.read(StepExport.write("box", listOf(box), "2026-11-18T00:00:00"), "box.step").document, "box")
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        pull(session, Vec3.Z, "5")
        pull(session, Vec3.Z, "8")
        pull(session, Vec3.X, "3")
        pull(session, Vec3.X, "4")
        val import = session.part.features.single()
        assertIs<ImportedFeature>(import.definition, "nothing added")
        assertEquals(2, import.faceLocations.size, "one location for each face pulled")
    }

    @Test
    fun aMadeFacePulledAgainSetsItsMakersSize() = uiTest {
        val session = Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first, "block")
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        pull(session, Vec3.X, "3")
        pull(session, Vec3.X, "4")
        pull(session, Vec3(0.0, 0.0, -1.0), "2")
        pull(session, Vec3(0.0, 0.0, -1.0), "6")
        val block = session.part.features.single()
        assertEquals(emptyList(), block.faceLocations, "the extrusion's own sizes moved, no location added")
    }
}
