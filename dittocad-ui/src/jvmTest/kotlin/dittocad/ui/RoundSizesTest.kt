package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import dittocad.kernel.geometry.Cylinder
import kotlin.test.Test

/**
 * A picked round face shows its radius, never a diameter, and where a number drives it, as the sample's hole's radius
 * parameter does, that size is clicked and typed like any other (report 485).
 */
@OptIn(ExperimentalTestApi::class)
class RoundSizesTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    @Test
    fun aPickedHolesRadiusShowsAndOpensToType() = uiTest {
        sample.view.select(sample.scene.faces.first { it.face.surface is Cylinder })
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithTag("$DRIVEN_SIZE:${SizeField.RADIUS.label}").performClick()
        waitForIdle()
        onNodeWithTag(SIZE_EDITOR).assertExists("the radius opens to type")
    }
}
