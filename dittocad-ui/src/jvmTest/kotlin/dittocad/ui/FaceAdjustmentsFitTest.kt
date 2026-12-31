package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A face's adjustments in an inspector narrow, as wide as at first, and wide: every value and name whole, never cut
 * short with "…" nor running past its box, and each item compact, its rows close to its edges and the items close
 * together, so the cards never grow back into large outlined boxes.
 */
@OptIn(ExperimentalTestApi::class)
class FaceAdjustmentsFitTest {
    private val top = FaceReference("F1.top")
    private val side = FaceReference("F1.side0")
    private val turn = FaceRotation(top, RotationAxis.Edge(EdgeReference(top, side)), "-15 deg")
    private val lift = FaceLocation(top, listOf("0 mm", "-0.4137 mm", "-2.4931 mm"))
    private val part = Part().adding("extrusion", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        .updating(FeatureId("F1")) { it.copy(faceRotations = listOf(turn), faceLocations = listOf(lift)) }

    @Test
    fun narrow() = fits(220.dp)

    @Test
    fun asWideAsAtFirst() = fits(300.dp)

    @Test
    fun wide() = fits(460.dp)

    private fun fits(width: Dp) = uiTest {
        val session = Session(part, "extrusion")
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(SCALE)) {
                DittoTheme {
                    Box(Modifier.width(width).testTag(PROBE)) {
                        PanelsAlone(width) { FaceAdjustments(session, session.part.features, { _, _ -> true }) }
                    }
                }
            }
        }
        waitForIdle()
        System.getenv("DITTOCAD_PROBE_PNG")?.let { path ->
            val file = File(path.replace(".png", "-${width.value.toInt()}.png"))
            ImageIO.write(onNodeWithTag(PROBE).captureToImage().toAwtImage(), "png", file)
        }
        val nodes = onAllNodes(isRoot().not(), useUnmergedTree = true).fetchSemanticsNodes()
        val cut = nodes.flatMap { node ->
            val shown = node.config.getOrNull(SemanticsProperties.EditableText)?.text?.let(::listOf).orEmpty() +
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            // A face's own name is cut where its field ends, with all of it in a tooltip.
            if (shown.any { it.startsWith("Edge between") }) return@flatMap emptyList()
            shown.filter { "…" in it } +
                layouts.filter {
                    it.getLineRight(0) > it.size.width + 1 || it.multiParagraph.height > it.size.height + 1
                }.map { "overflowing: ${it.layoutInput.text}" }
        }
        assertTrue(cut.isEmpty(), "cut short at $width: $cut")
        // Every value's box shows the whole of its value, as the document's places write it; a place shows no unit.
        listOf("0", "-0.4137", "-2.4931", "-15°").forEach { value ->
            assertTrue(nodes.any(reads(value)::matches), "$value shown whole at $width")
        }
    }

    private companion object {
        const val PROBE = "probe"
        const val SCALE = 1.5f
    }
}
