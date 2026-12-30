package dittocad.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Drawn off-screen: a picked or pointed-at edge shows no arrows at its ends, a pointed-at point shows its free ways;
 * the size field open on the model is solid and as wide as its text, so the size's line never shows through it.
 */
@OptIn(ExperimentalTestApi::class)
class SketchEndsAndSizeFieldLookTest {
    private val camera = Camera(Vec3.ZERO, VIEW_DISTANCE, -PI / 2, PI / 2)
    private var free: Color? = null

    /** A free level line from (-40, 0) to (0, 0), the sketch open in a viewport [SIDE] wide and tall. */
    private fun ComposeUiTest.opened(): Pair<Session, FeatureId> {
        val (s1, a) = SketchDefinition().addingPoint(-LINE, 0.0)
        val (s2, b) = s1.addingPoint(0.0, 0.0)
        val (s3, _) = s2.addingCurve { SketchCurve.Line(it, a, b) }
        val (part, sketchId) = Part().adding("sketch", SketchFeature(s3))
        val session = Session(part, "sketch")
        session.view.camera = camera
        session.view.sketch.open(sketchId)
        setContent {
            DittoTheme {
                free = Ditto.colors.primary
                Viewport(session, menu = {}, opens = { _, _ -> }, modifier = Modifier.size(SIDE.dp))
            }
        }
        settle()
        return session to sketchId
    }

    private fun ComposeUiTest.settle() {
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    private fun line(session: Session, id: FeatureId) = (session.part.feature(id).definition as SketchFeature).sketch.curves.single()

    /** Pixels in the free colour just above and below the line's start, where the arrows across the line would stand. */
    private fun ComposeUiTest.arrowPixels(): Int {
        val pixels = onRoot().captureToImage().toPixelMap()
        val end = camera.project(Vec3(-LINE, 0.0, 0.0), pixels.width, pixels.height)!!.pixel
        val (x, y) = end.x.roundToInt() to end.y.roundToInt()
        val across = (ACROSS_FROM..ACROSS_TO).flatMap { dy -> (-NEAR..NEAR).flatMap { dx -> listOf(x + dx to y - dy, x + dx to y + dy) } }
        return across.count { (px, py) -> pixels[px, py] == free }
    }

    @Test
    fun aPickedEdgeShowsNoArrowsAtItsEnds() = uiTest {
        val (session, id) = opened()
        session.view.sketch.pick(SketchItem.Curve(line(session, id).id), adding = false)
        settle()
        assertEquals(0, arrowPixels(), "a picked edge's free ends show no arrows")
    }

    @Test
    fun anEdgeUnderThePointerShowsNoArrowsAtItsEnds() = uiTest {
        val (session, id) = opened()
        session.view.sketch.hovered = SketchItem.Curve(line(session, id).id)
        settle()
        assertEquals(0, arrowPixels(), "an edge under the pointer shows no arrows at its ends")
    }

    @Test
    fun aPointUnderThePointerShowsTheWaysItCanMove() = uiTest {
        val (session, id) = opened()
        session.view.sketch.hovered = SketchItem.Point(line(session, id).points.first())
        settle()
        assertTrue(arrowPixels() > 0, "a free point under the pointer shows its arrows")
    }

    @Test
    fun theFieldOfASizeBeingDrawnIsSolidAndAsWideAsItsText() = uiTest {
        val (session, id) = opened()
        session.view.sketch.use(SketchTool.RECTANGLE)
        val pointer = SketchPointer(session, id, camera, SIDE to SIDE, reach = REACH)
        pointer.click(pixel(-LINE, -LINE), adding = false)
        pointer.hover(pixel(0.0, -LINE / 2))
        "40".forEach { session.typeSize(it) }
        settle()
        val field = onNodeWithTag(SIZE_EDITOR).fetchSemanticsNode().boundsInRoot
        assertTrue(field.width < NARROW * density.density, "as wide as its text, not ${field.width} px")
        val pixels = onRoot().captureToImage().toPixelMap()
        val row = field.center.y.roundToInt()
        // Inside its left border, where the size's line runs behind it, only the field's own ground shows.
        val inside = (field.left.roundToInt() + BORDER..field.left.roundToInt() + BORDER + NEAR).map { pixels[it, row] }
        assertEquals(1, inside.distinct().size, "the field's ground is one solid colour: $inside")
        assertTrue(free !in inside, "no size line shows through the field")
    }

    @Test
    fun theFieldOfAStandingSizeIsAsWideAsItsText() = uiTest {
        opened()
        val size = SemanticsMatcher("a size on the model") {
            it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith(DRIVEN_SIZE) == true
        }
        onAllNodes(size)[0].performClick()
        settle()
        val field = onNodeWithTag(SIZE_EDITOR).fetchSemanticsNode().boundsInRoot
        assertTrue(field.width < STANDING_NARROW * density.density, "as wide as its text, not ${field.width} px")
    }

    private fun pixel(x: Double, y: Double): Offset =
        camera.project(Vec3(x, y, 0.0), SIDE, SIDE)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private companion object {
        const val SIDE = 400
        const val VIEW_DISTANCE = 120.0
        const val LINE = 40.0
        const val REACH = 8f
        const val SETTLE_FRAMES = 3

        // The arrows reach 16 dp from their point; the dot under the pointer is 5 dp.
        const val ACROSS_FROM = 8
        const val ACROSS_TO = 14
        const val NEAR = 2

        // Past the field's outline.
        const val BORDER = 3

        // Wider than "40" in its field, narrower than a field stretched over its size line.
        const val NARROW = 64

        // Wider than "Length of the line 40 mm" in its field, narrower than the whole view.
        const val STANDING_NARROW = 240
    }
}
