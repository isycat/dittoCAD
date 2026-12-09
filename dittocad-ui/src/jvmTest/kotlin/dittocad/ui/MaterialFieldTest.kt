package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dittocad.exchange.step.Colour
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Material
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.Finish
import dittocad.viewport.Rgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A volume's material is chosen in a popup beside the inspector, over the colour its file gave it, which comes back when
 * the choice is taken back: its base colour, how metallic and rough, its glow and its opacity, each drawn on the model
 * as it is set, and each drag one edit (report 304; the owner, 2026-11-16).
 */
@OptIn(ExperimentalTestApi::class)
class MaterialFieldTest {
    private val red = Colour(200, 30, 40)
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val text = StepExport.write("block", listOf(StepSolid("block", block, red)), "2026-11-11T00:00:00")
    private val session = Session(StepDocuments.read(text, "block.step").document, "block")
    private val workspace = Workspace(session)
    private val feature = session.part.features.single().id
    private val body = BodyId.of(feature)

    private fun drawn(): Rgb = session.scene.body(body.value)!!.color

    private fun finish(): Finish = session.scene.body(body.value)!!.finish

    private fun chosen(): Material? = session.part.features.single().material

    @Test
    fun aVolumesBaseColourIsChosenOverItsFilesAndTakenBack() = uiTest {
        assertEquals(Rgb(200, 30, 40), drawn(), "drawn in the file's colour")
        session.view.select(Selection.Body(body))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithContentDescription("Material ${red.hex}").performClick()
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
        assertEquals(Material(Colour(255, 255, 255)), chosen())
        assertEquals(Rgb(255, 255, 255), drawn())
        session.undo()
        assertNull(chosen(), "the whole drag is one edit")
        session.redo()
        waitForIdle()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onAllNodesWithTag(MATERIAL_POPUP).assertCountEquals(0)
        onNodeWithContentDescription("Back to from the file").performClick()
        waitForIdle()
        assertNull(chosen())
        assertEquals(Rgb(200, 30, 40), drawn(), "the file's colour again")
    }

    @Test
    fun thePopupOpensBesideThePanelWhichDoesNotMoveAndSetsEachOfTheMaterial() = uiTest {
        session.view.select(Selection.Body(body))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val panel = onNodeWithTag("$PANEL:Inspector").getBoundsInRoot()
        onNodeWithContentDescription("Material ${red.hex}").performClick()
        waitForIdle()
        val popup = onNodeWithTag(MATERIAL_POPUP).getBoundsInRoot()
        assertEquals(panel, onNodeWithTag("$PANEL:Inspector").getBoundsInRoot(), "nothing in the panel moves as the popup opens")
        assertTrue(popup.right <= panel.left || popup.left >= panel.right, "the popup stands beside the panel: $popup, $panel")

        fun press(level: String, along: Float) {
            onNodeWithContentDescription(level).performMouseInput { click(Offset(width * along, height / 2f)) }
        }
        press("Metallic", 0.75f)
        waitForIdle()
        assertEquals(0.75, chosen()?.metallic, "three quarters along the bar")
        assertEquals(red, chosen()?.base, "a material starts from the colour shown")
        press("Roughness", 0.2f)
        press("Opacity", 0.5f)
        waitForIdle()
        onNodeWithContentDescription("Emissive colour").performClick()
        waitForIdle()
        // The square's top right is the hue at full strength: red, with no hue chosen. Its corners are rounded off, so
        // the press is inside it and the drag ends past the corner.
        onNodeWithContentDescription("Saturation and value").performMouseInput {
            moveTo(Offset(width / 2f, height / 2f))
            press()
            moveTo(Offset(width + 20f, -20f))
            release()
        }
        waitForIdle()
        assertEquals(Material(red, metallic = 0.75, roughness = 0.2, emissive = Colour(255, 0, 0), opacity = 0.5), chosen())
        assertEquals(Finish(0.75, 0.2, Rgb(255, 0, 0), 0.5), finish(), "the model is drawn as the material says")
        assertEquals(Rgb(200, 30, 40), drawn(), "in its base colour")
        // Each press was one edit.
        repeat(4) { session.undo() }
        assertNull(chosen())
    }

    @Test
    fun eachValueIsTypedAsEveryValueIsItsUnitLeftAlone() = uiTest {
        session.view.select(Selection.Body(body))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithContentDescription("Material ${red.hex}").performClick()
        waitForIdle()

        fun type(label: String, typed: String) {
            val box = onNodeWithTag("$MATERIAL_VALUE:$label")
            box.performClick()
            waitForIdle()
            typed.forEach { box.performTextInput(it.toString()) }
            box.performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
        }
        // Focused, the number alone is selected: what is typed replaces it, a key at a time, and the % stays.
        type("Metallic", "65")
        assertEquals(0.65, chosen()?.metallic)
        onNodeWithTag("$MATERIAL_VALUE:Metallic").assertTextEquals("65%")
        // The hash is the code's unit: the code alone is typed.
        type("Hex", "7673c6")
        assertEquals(Colour(0x76, 0x73, 0xc6), chosen()?.base)
        onNodeWithTag("$MATERIAL_VALUE:Hex").assertTextEquals("#7673c6")
        // How strongly it glows, up to ten times its colour.
        type(GLOW, "350")
        assertEquals(3.5, chosen()?.emissiveIntensity)
    }

    @Test
    fun hueSaturationAndValueRoundTrip() {
        listOf(red, Colour(0, 0, 0), Colour(255, 255, 255), Colour(12, 200, 99), Colour(255, 0, 255), Colour(202, 209, 238)).forEach {
            assertEquals(it, colourOf(hsvOf(it)), it.hex)
        }
    }
}
