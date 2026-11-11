package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.exchange.step.Colour
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.Rgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A volume's colour is chosen in the inspector, over the one its file gave it, which comes back when the choice is
 * taken back; a pick across the picker is one edit (report 304).
 */
@OptIn(ExperimentalTestApi::class)
class ColourFieldTest {
    private val red = Colour(200, 30, 40)
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val text = StepExport.write("block", listOf(StepSolid("block", block, red)), "2026-11-11T00:00:00")
    private val session = Session(StepDocuments.read(text, "block.step").document, "block")
    private val workspace = Workspace(session)
    private val feature = session.part.features.single().id
    private val body = BodyId.of(feature)

    private fun drawn(): Rgb = session.scene.body(body.value)!!.color

    @Test
    fun aVolumesColourIsChosenOverItsFilesAndTakenBack() = runComposeUiTest {
        assertEquals(Rgb(200, 30, 40), drawn(), "drawn in the file's colour")
        session.view.select(Selection.Body(body))
        setContent { App(workspace) }
        waitForIdle()
        onNodeWithContentDescription("Colour ${red.hex}").performClick()
        waitForIdle()
        // Its top left is white, whatever the hue.
        onNodeWithContentDescription("Saturation and value").performMouseInput {
            moveTo(Offset(width / 2f, height / 2f))
            press()
            moveTo(Offset(width / 3f, height / 3f))
            // Past the corner: the pick stays in the square, at its white corner.
            moveTo(Offset(-20f, -20f))
            release()
        }
        waitForIdle()
        assertEquals("#ffffff", session.part.features.single().colour)
        assertEquals(Rgb(255, 255, 255), drawn())
        session.undo()
        assertNull(session.part.features.single().colour, "the whole drag is one edit")
        session.redo()
        waitForIdle()
        onNodeWithContentDescription("Back to from the file").performClick()
        waitForIdle()
        assertNull(session.part.features.single().colour)
        assertEquals(Rgb(200, 30, 40), drawn(), "the file's colour again")
    }

    @Test
    fun hueSaturationAndValueRoundTrip() {
        listOf(red, Colour(0, 0, 0), Colour(255, 255, 255), Colour(12, 200, 99), Colour(255, 0, 255), Colour(202, 209, 238)).forEach {
            assertEquals(it, colourOf(hsvOf(it)), it.hex)
        }
    }
}
