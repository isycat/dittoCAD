package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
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
import kotlin.test.assertEquals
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
                        Column { FaceAdjustments(session, session.part.features) { _, _ -> true } }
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
            shown.filter { "…" in it } + layouts.filter { it.hasVisualOverflow }.map { "overflowing: ${it.layoutInput.text}" }
        }
        assertTrue(cut.isEmpty(), "cut short at $width: $cut")
        // Every value's box shows the whole of its value, as the document's places write it.
        listOf("0", "-0.4137", "-2.4931", "-15°").forEach { value ->
            assertTrue(nodes.any { it.config.getOrNull(SemanticsProperties.EditableText)?.text == value }, "$value shown whole at $width")
        }
        val items = onAllNodes(hasTestTag(INSPECTOR_ITEM), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, items.size)
        val most = MOST_INSET.value * SCALE
        items.forEach { item ->
            val inside = item.descendants().map { it.boundsInRoot }.filter { it.height > 0f }
            val bounds = item.boundsInRoot
            assertTrue(inside.minOf { it.top } - bounds.top <= most, "an item's title stands at its top at $width")
            val foot = bounds.bottom - inside.maxOf { it.bottom }
            assertTrue(foot <= MOST_FOOT.value * SCALE, "an item's last row stands at its foot at $width: ${foot / SCALE} dp")
            assertTrue(bounds.right - inside.maxOf { it.right } <= most, "an item's rows reach its end at $width")
        }
        val gap = items[1].boundsInRoot.top - items[0].boundsInRoot.bottom
        assertTrue(gap <= most, "items stand close together at $width: ${gap / SCALE} dp apart")
    }

    private fun SemanticsNode.descendants(): List<SemanticsNode> = children.flatMap { listOf(it) + it.descendants() }

    private companion object {
        const val PROBE = "probe"
        const val SCALE = 1.5f

        // The most room between an item's edge and what it holds, or between two items.
        val MOST_INSET = 6.dp

        // Under the last row: its own room under its box, and the item's inset.
        val MOST_FOOT = 9.dp
    }
}
