package dittocad.ui

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** In a panel every value starts on one left edge and ends on one right edge, a location's three as any other. */
@OptIn(ExperimentalTestApi::class)
class ValuesLineUpTest {
    private fun ComposeUiTest.bounds(what: SemanticsMatcher): DpRect = onNode(what, useUnmergedTree = true).getUnclippedBoundsInRoot()

    private fun ComposeUiTest.axis(row: String, axis: String) =
        bounds(hasContentDescription("$row $axis") and hasAnyAncestor(hasTestTag("$XYZ_FIELD:$row")))

    private fun ComposeUiTest.picture(name: String) = System.getenv("DITTOCAD_PROBE_PNG")?.let { path ->
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(path.replace(".png", "-$name.png")))
    }

    private fun same(what: String, one: Float, other: Float) = assertTrue(abs(one - other) <= 1f, "$what: $one and $other")

    @Test
    fun aVolumesLocationAndRotationLineUpWithItsSizes() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        session.view.select(Selection.Feature(session.part.features.first().id))
        setContent { DittoScreen(Workspace(session)) }
        waitForIdle()
        picture("volume")
        val width = bounds(hasTestTag("$NUMBER_FIELD:Width"))
        same("left of location and width", axis(LOCATION_ROW, "X").left.value, width.left.value)
        same("right of location and width", axis(LOCATION_ROW, "Z").right.value, width.right.value)
        same("left of location and rotation", axis(LOCATION_ROW, "X").left.value, axis(ROTATION_ROW, "X").left.value)
        same("right of location and rotation", axis(LOCATION_ROW, "Z").right.value, axis(ROTATION_ROW, "Z").right.value)
    }

    @Test
    fun aParametersRangeStandsUnderItsValue() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE).also { it.view.select(Selection.Part(it.active)) }
        session.setParameterRange(ParameterScope.OfPart(session.active), "thickness", "2 mm", "20 mm")
        setContent { DittoScreen(Workspace(session)) }
        waitForIdle()
        onNodeWithContentDescription("Range of thickness").performClick()
        waitForIdle()
        picture("parameters")
        same("left", bounds(hasTestTag("$NUMBER_FIELD:thickness")).left.value, bounds(hasTestTag("$NUMBER_FIELD:min")).left.value)
        assertTrue(bounds(hasTestTag("$NUMBER_FIELD:max")).top >= bounds(hasTestTag("$NUMBER_FIELD:thickness")).bottom - 1.dp, "under it")
    }
}
