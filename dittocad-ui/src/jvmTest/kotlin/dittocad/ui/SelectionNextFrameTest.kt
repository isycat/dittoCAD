package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import com.isycat.compose.ditto.DarkColors
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.viewport.MarkRuns
import dittocad.viewport.ModelFrame
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A pick's highlight is in the very next frame's scene, and picking a part in a large assembly works on that part alone
 * rather than walking or re-marking every other part (PERF-19).
 */
@OptIn(ExperimentalTestApi::class)
class SelectionNextFrameTest {
    @Test
    fun aClickPicksAFaceAndItsHighlightIsInTheVeryNextFramesScene() = uiTest {
        val part = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("80 mm", "60 mm"), "20 mm")).first
        val session = Session(part, "plate")
        val frames = mutableListOf<ModelFrame>()
        val workspace = Workspace(session, modelDrawing = { _, frame, _ -> frames += frame })
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertTrue(frames.isNotEmpty(), "initial frame drawn")
        assertTrue(frames.last().look.marks.all { it == null }, "nothing highlighted before the click")

        val view = onNodeWithContentDescription(Language.spoken.modelView())
        val size = view.fetchSemanticsNode().size
        val topMiddle = assertNotNull(session.view.camera.project(Vec3(40.0, 30.0, 20.0), size.width, size.height)).pixel
        val at = Offset(topMiddle.x.toFloat(), topMiddle.y.toFloat())

        mainClock.autoAdvance = false
        try {
            frames.clear()
            view.performMouseInput { click(at) }
            if (frames.isEmpty()) mainClock.advanceTimeByFrame()
            assertEquals(1, frames.size, "only the very next frame was drawn after the click")
            val picked = assertIs<Selection.Faces>(session.view.selection).faces.single()
            val next = frames.single()
            val id = next.scene.idOf(picked)
            assertTrue(id > 0, "picked face is in the scene")
            val mark = assertNotNull(next.look.marks[id], "the picked face's highlight is in the very next frame's scene")
            assertTrue(mark.weight >= PICKED_WEIGHT, "the mark is a selection highlight, not hover alone: $mark")

            frames.clear()
            session.view.select(Selection.Empty)
            session.view.hovering = null
            mainClock.advanceTimeByFrame()
            assertEquals(1, frames.size, "only the very next frame was drawn after deselecting")
            assertNull(frames.single().look.marks[id], "deselecting clears the highlight in the very next frame")
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test
    fun aPartPickedInAMultiPartDocumentIsHighlightedInTheVeryNextFramesScene() = uiTest {
        val session = Session(partsDocument(FEW_PARTS), "parts")
        session.view.enterPart(null)
        val frames = mutableListOf<ModelFrame>()
        val workspace = Workspace(session, modelDrawing = { _, frame, _ -> frames += frame })
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertTrue(frames.isNotEmpty(), "initial frame drawn")

        val pickedPart = PartId("P$FEW_PARTS")
        val otherPart = PartId("P2")
        mainClock.autoAdvance = false
        try {
            frames.clear()
            session.view.select(Selection.Part(pickedPart))
            mainClock.advanceTimeByFrame()
            assertEquals(1, frames.size, "only the very next frame was drawn after picking the part")
            val next = frames.single()
            val pickedFaces = highlightedFaces(session, Selection.Part(pickedPart))
            val otherFaces = highlightedFaces(session, Selection.Part(otherPart))
            assertTrue(pickedFaces.isNotEmpty(), "the picked part has drawn faces")
            assertTrue(pickedFaces.all { next.look.marks[next.scene.idOf(it)] != null }, "every face of the picked part is lit")
            assertTrue(otherFaces.all { next.look.marks[next.scene.idOf(it)] == null }, "unrelated parts stay unlit")
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test
    fun aSelectedSketchIsDrawnInTheVeryNextFrame() = uiTest {
        val part = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("80 mm", "60 mm"), "20 mm")).first
        val session = Session(part, "plate")
        session.newSketch()
        val sketch = assertNotNull(session.view.sketch.feature)
        val (withStart, start) = assertNotNull(sketchOf(session, sketch)).addingPoint(0.0, 30.0)
        val (withEnd, end) = withStart.addingPoint(80.0, 30.0)
        val (made, _) = withEnd.addingCurve { SketchCurve.Line(it, start, end) }
        session.editSketch(sketch) { made }
        session.view.sketch.open(null)
        session.view.select(Selection.Empty)
        session.view.turning = null

        val frames = mutableListOf<ModelFrame>()
        val workspace = Workspace(session, modelDrawing = { _, frame, _ -> frames += frame })
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val before = pickedPixels(onRoot().captureToImage().toPixelMap())

        mainClock.autoAdvance = false
        try {
            frames.clear()
            session.view.select(Selection.Feature(sketch))
            mainClock.advanceTimeByFrame()
            assertEquals(1, frames.size, "only the very next frame was drawn after selecting the sketch")
            val after = pickedPixels(onRoot().captureToImage().toPixelMap())
            assertTrue(after >= before + DRAWN_PIXELS, "the selected sketch is drawn in the very next frame ($after vs $before)")
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test
    fun pickingAPartInALargeAssemblyDoesWorkIndependentOfUnrelatedParts() {
        fun measure(count: Int): Triple<Long, Int, Long> {
            val session = Session(partsDocument(count), "parts")
            session.view.enterPart(null)
            val view = session.view
            val shown = view.shown
            val reach = view.reacher()
            val seenThrough = view.seesThrough()
            val kept = MarksKept()
            val unlit = Highlights(emptyList(), emptyList(), emptySet(), whole = false)
            val baseMarks = marksOf(shown, unlit, reach, DarkColors, seenThrough, kept)

            val target = Selection.Part(PartId("P$count"))
            val askedBefore = Drawing.bodiesAsked
            val madeBefore = kept.madeAgain
            val litMarkedBefore = kept.afterLitMarked
            val picked = highlightedFaces(session, target)
            val highlights = Highlights(picked, emptyList(), emptySet(), whole = true)
            val marks = marksOf(shown, highlights, reach, DarkColors, seenThrough, kept)
            val asked = Drawing.bodiesAsked - askedBefore
            val made = kept.madeAgain - madeBefore
            val litMarked = kept.afterLitMarked - litMarkedBefore

            // Scoped marks match unscoped marks face for face, and unchanged bodies report markedAs on pick and unpick.
            val unscoped = marksOf(shown, highlights, reach, DarkColors, seenThrough)
            assertEquals(unscoped.toList(), marks.toList(), "scoped marks match unscoped for $count parts")
            val unlitAgain = marksOf(shown, unlit, reach, DarkColors, seenThrough, kept)
            val secondBody = shown.bodies[1]
            val secondFirst = shown.idOf(shown.facesOf(secondBody.id).first())
            val secondLast = secondFirst + secondBody.mesh.faces.size - 1
            assertTrue((marks as MarkRuns).markedAs(baseMarks, secondFirst, secondLast), "unlit body markedAs on pick")
            assertTrue((unlitAgain as MarkRuns).markedAs(marks, secondFirst, secondLast), "unlit body markedAs on unpick")
            return Triple(asked, made, litMarked)
        }

        val few = measure(FEW_PARTS)
        val many = measure(MANY_PARTS)
        assertEquals(Triple(0L, 0, 1L), few, "picking one part among $FEW_PARTS asks no partOf, rebuilds no base, marks 1 body")
        assertEquals(few, many, "picking one part among $MANY_PARTS does the same work as among $FEW_PARTS")
    }

    private fun partsDocument(count: Int): Document {
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")
        val parts = (1..count).map { i -> Part().adding("block", block).first.copy(id = PartId("P$i"), name = "Part $i") }
        val places = parts.mapIndexed { i, part ->
            PartPlace(part.id, listOf((i % ROW * PITCH).toDouble(), (i / ROW * PITCH).toDouble(), 0.0))
        }
        return Document(parts = parts, nextPart = count + 1, places = places)
    }

    private fun pickedPixels(pixels: PixelMap): Int = (0 until pixels.height step PIXEL_STEP).sumOf { y ->
        (0 until pixels.width step PIXEL_STEP).count { x -> nearPicked(pixels[x, y]) }
    }

    private fun nearPicked(color: Color): Boolean = abs(color.red - Picked.red) <= TOLERANCE &&
        abs(color.green - Picked.green) <= TOLERANCE && abs(color.blue - Picked.blue) <= TOLERANCE

    private companion object {
        const val FEW_PARTS = 10
        const val MANY_PARTS = 1_000
        const val ROW = 10
        const val PITCH = 30
        const val PICKED_WEIGHT = 0.5
        const val DRAWN_PIXELS = 20
        const val PIXEL_STEP = 2
        const val TOLERANCE = 0.1f
    }
}
