package dittocad.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.ModelFrame
import kotlinx.coroutines.channels.Channel
import org.jetbrains.skia.Canvas
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Overlays drawn over the model (sizes, face arrows, turn rings, sketch lines, constraint marks, picked edges) use the
 * camera of the picture actually shown in this window frame rather than a newer live camera the GPU has not finished
 * yet (CAD-143), and fall back to the live camera where no shared picture is shown or another view's picture is on
 * screen.
 */
@OptIn(ExperimentalTestApi::class)
class OverlayCameraSyncTest {
    /**
     * A [ModelSurface] whose GPU delivers pictures on demand, one or more frames behind [PartView.camera], taking each
     * delivered picture at the start of the window frame ([withFrameNanos]) before Compose lays out overlays.
     */
    private class LaggedSurface : ModelSurface {
        private data class Shown(val owner: Any, val camera: Camera, val frame: Transform)

        private val ready = Channel<Shown>(Channel.CONFLATED)
        private var shown: Shown? by mutableStateOf(null)
        val received = mutableListOf<ModelFrame>()

        override fun draw(canvas: Canvas, frame: ModelFrame, ready: () -> Unit) {
            received += frame
        }

        override fun shownCamera(owner: Any, frame: Transform): Camera? = shown?.takeIf { it.owner === owner && it.frame == frame }?.camera

        /** Schedules [frame]'s finished picture to be taken at the start of the next window frame. */
        fun deliver(frame: ModelFrame) {
            ready.trySend(Shown(checkNotNull(frame.owner), frame.framing.camera, frame.viewFrame))
        }

        /** Directly installs a shown picture of [owner] in [frame], for testing cross-tab / cross-frame fallback. */
        fun showImmediate(owner: Any, camera: Camera, frame: Transform = Transform.IDENTITY) {
            shown = Shown(owner, camera, frame)
        }

        @Composable
        override fun Host(modifier: Modifier) {
            LaunchedEffect(this) {
                while (true) {
                    val next = ready.receive()
                    withFrameNanos { shown = next }
                }
            }
        }
    }

    @Test
    fun sizesAndFaceArrowFollowTheShownPicturesCameraNotANewerLiveCamera() = uiTest {
        val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
        val session = Session(part, "block")
        session.view.camera = START
        session.view.select(session.scene.faces.first { it.face.name.value.endsWith("top") })
        val surface = LaggedSurface()
        val workspace = Workspace(session, modelDrawing = surface)
        setContent { DittoScreen(workspace) }
        settle()

        val frame0 = surface.received.last()
        surface.deliver(frame0)
        stepFrame()
        val sizeTag = "$DRIVEN_SIZE:${SizeField.WIDTH.label}"
        val arrowTag = "$DRAG_HANDLE:${HandleName.DISTANCE}"
        val sizeAtC0 = positionOf(sizeTag)
        val arrowAtC0 = positionOf(arrowTag)

        // Orbit the live camera without the GPU finishing C1's picture yet: overlays must stay on C0's picture.
        val c1 = START.orbited(TURN, 0.0)
        session.view.camera = c1
        stepFrame()
        val frame1 = surface.received.last()
        assertEquals(c1, frame1.framing.camera, "the GPU was asked to draw C1")
        assertEquals(sizeAtC0, positionOf(sizeTag), "size jumped ahead of C0's picture to C1")
        assertEquals(arrowAtC0, positionOf(arrowTag), "face arrow jumped ahead of C0's picture to C1")

        // Now C1's picture finishes at frame start while the live camera advances to C2: overlays must land on C1 in this frame.
        val c2 = START.orbited(TURN * 2, 0.0)
        surface.deliver(frame1)
        session.view.camera = c2
        stepFrame()
        val frame2 = surface.received.last()
        assertEquals(c2, frame2.framing.camera, "the GPU was asked to draw C2")
        val sizeAtC1 = positionOf(sizeTag)
        val arrowAtC1 = positionOf(arrowTag)
        assertNotEquals(sizeAtC0, sizeAtC1, "size did not advance to C1 in the frame C1's picture was taken")
        assertNotEquals(arrowAtC0, arrowAtC1, "face arrow did not advance to C1 in the frame C1's picture was taken")

        // Deliver C2's picture: overlays advance again from C1 to C2, proving the prior frame drew C1 rather than C2.
        surface.deliver(frame2)
        stepFrame()
        assertNotEquals(sizeAtC1, positionOf(sizeTag), "size had already jumped to C2 while C1 was shown")
        assertNotEquals(arrowAtC1, positionOf(arrowTag), "arrow had already jumped to C2 while C1 was shown")
    }

    @Test
    fun turnRingsFollowTheShownPicturesCamera() = uiTest {
        val (part, id) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm"))
        val session = Session(part, "block")
        session.view.camera = START
        val surface = LaggedSurface()
        val workspace = Workspace(session, modelDrawing = surface)
        session.view.select(Selection.Body(session.evaluation.bodies.keys.first { it.creator == id }))
        assertTrue(workspace.runKeys("R"), "Rotate tool opened its turn rings")
        setContent { DittoScreen(workspace) }
        settle()

        val ringTag = "$DRAG_HANDLE:${HandleName.TURN[0]}"
        surface.deliver(surface.received.last())
        stepFrame()
        val ringAtC0 = positionOf(ringTag)

        session.view.camera = START.orbited(TURN, 0.0)
        stepFrame()
        val frame1 = surface.received.last()
        assertEquals(ringAtC0, positionOf(ringTag), "turn ring jumped ahead of C0's picture")

        surface.deliver(frame1)
        session.view.camera = START.orbited(TURN * 2, 0.0)
        stepFrame()
        val ringAtC1 = positionOf(ringTag)
        assertNotEquals(ringAtC0, ringAtC1, "turn ring did not move to C1 when C1's picture was taken")

        surface.deliver(surface.received.last())
        stepFrame()
        assertNotEquals(ringAtC1, positionOf(ringTag), "turn ring had jumped ahead to C2 while C1 was shown")
    }

    @Test
    fun sketchLinesAndConstraintMarksFollowTheShownPicturesCamera() = uiTest {
        val (s1, a) = SketchDefinition().addingPoint(0.0, 0.0)
        val (s2, b) = s1.addingPoint(40.0, 0.0)
        val (s3, line) = s2.addingCurve { SketchCurve.Line(it, a, b) }
        val constrained = s3.copy(constraints = listOf(SketchConstraint.Horizontal(line)))
        val (part, sketchId) = Part().adding("sketch", SketchFeature(constrained))
        val session = Session(part, "sketch")
        session.view.camera = START
        session.view.sketch.open(sketchId)
        val surface = LaggedSurface()
        setContent {
            CompositionLocalProvider(LocalModelDrawing provides surface) {
                DittoTheme { Viewport(session, menu = {}, opens = { _, _ -> }, modifier = Modifier.fillMaxSize()) }
            }
        }
        settle()

        val markTag = "$CONSTRAINT_MARK:0"
        surface.deliver(surface.received.last())
        stepFrame()
        val markAtC0 = positionOf(markTag)
        val pixelsAtC0 = onRoot().captureToImage().toPixelMap()

        // Orbit live camera to C1 while C0's picture is still shown: sketch canvas pixels and constraint mark stay at C0.
        session.view.camera = START.orbited(TURN, 0.0)
        stepFrame()
        val frame1 = surface.received.last()
        assertEquals(markAtC0, positionOf(markTag), "constraint mark jumped ahead of C0's picture")
        assertEquals(0, differentPixels(pixelsAtC0, onRoot().captureToImage().toPixelMap()), "sketch canvas jumped ahead of C0's picture")

        // Deliver C1's picture at frame start while live camera moves to C2: both sketch canvas and mark advance to C1.
        surface.deliver(frame1)
        session.view.camera = START.orbited(TURN * 2, 0.0)
        stepFrame()
        val markAtC1 = positionOf(markTag)
        val pixelsAtC1 = onRoot().captureToImage().toPixelMap()
        assertNotEquals(markAtC0, markAtC1, "constraint mark did not advance to C1 when C1's picture was taken")
        assertTrue(differentPixels(pixelsAtC0, pixelsAtC1) > 0, "sketch canvas did not redraw for C1 when C1's picture was taken")

        // Deliver C2's picture: mark and canvas advance again, proving the previous frame matched C1 and not C2.
        surface.deliver(surface.received.last())
        stepFrame()
        assertNotEquals(markAtC1, positionOf(markTag), "constraint mark had jumped ahead to C2 while C1 was shown")
        assertTrue(
            differentPixels(pixelsAtC1, onRoot().captureToImage().toPixelMap()) > 0,
            "sketch canvas had jumped ahead to C2 while C1 was shown",
        )
    }

    @Test
    fun pickedEdgesAndDatumsFollowTheShownPicturesCamera() = uiTest {
        val withBlock = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
        val part = withBlock.adding("axis", ConstructionFeature(Datum.Line())).first
        val session = Session(part, "datums and edges")
        session.view.camera = START
        val body = session.scene.bodies.first()
        val edge = body.body.faces.first().edges.first()
        val faces = body.body.faces.filter { edge in it.edges }.map { it.name }.toSet()
        session.view.select(Selection.Edges(listOf(EdgeKey(body.id, edge, faces))))
        val surface = LaggedSurface()
        setContent {
            CompositionLocalProvider(LocalModelDrawing provides surface) {
                DittoTheme { Viewport(session, menu = {}, opens = { _, _ -> }, modifier = Modifier.fillMaxSize()) }
            }
        }
        settle()

        surface.deliver(surface.received.last())
        stepFrame()
        val pixelsAtC0 = onRoot().captureToImage().toPixelMap()

        session.view.camera = START.orbited(TURN, 0.0)
        stepFrame()
        val frame1 = surface.received.last()
        assertEquals(0, differentPixels(pixelsAtC0, onRoot().captureToImage().toPixelMap()), "edges/datum jumped ahead of C0's picture")

        surface.deliver(frame1)
        session.view.camera = START.orbited(TURN * 2, 0.0)
        stepFrame()
        val pixelsAtC1 = onRoot().captureToImage().toPixelMap()
        assertTrue(differentPixels(pixelsAtC0, pixelsAtC1) > 0, "edges/datum did not redraw for C1 when C1's picture was taken")

        surface.deliver(surface.received.last())
        stepFrame()
        assertTrue(
            differentPixels(pixelsAtC1, onRoot().captureToImage().toPixelMap()) > 0,
            "edges/datum had jumped ahead to C2 while C1 was shown",
        )
    }

    @Test
    fun anotherTabsOrCoordinateFramesPictureFallsBackToTheLiveCamera() = uiTest {
        val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
        val session = Session(part, "block")
        session.view.camera = START
        session.view.select(session.scene.faces.first { it.face.name.value.endsWith("top") })
        val surface = LaggedSurface()
        val workspace = Workspace(session, modelDrawing = surface)
        setContent { DittoScreen(workspace) }
        settle()

        val c0 = START
        val c1 = START.orbited(TURN, 0.0)
        val arrowTag = "$DRAG_HANDLE:${HandleName.DISTANCE}"
        // Picture belongs to another tab's owner: overlays must fall back to the live camera, not the other tab's.
        surface.showImmediate(owner = Any(), camera = c0)
        session.view.camera = c0
        stepFrame()
        val posAtC0 = positionOf(arrowTag)

        session.view.camera = c1
        stepFrame()
        val posAtC1 = positionOf(arrowTag)
        assertNotEquals(posAtC0, posAtC1, "overlays stayed stuck on another tab's camera instead of falling back to live")

        // Picture belongs to this owner, but from another coordinate frame (entering/leaving a translated part): falls back.
        surface.showImmediate(owner = session.view, camera = c0, frame = Transform.translation(Vec3(50.0, 0.0, 0.0)))
        stepFrame()
        assertEquals(posAtC1, positionOf(arrowTag), "overlays used a picture camera from a different coordinate frame")
    }

    @Test
    fun withoutASharedSurfaceOverlaysFollowTheLiveCameraDirectly() = uiTest {
        val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
        val session = Session(part, "block")
        session.view.camera = START
        session.view.select(session.scene.faces.first { it.face.name.value.endsWith("top") })
        val workspace = Workspace(session, modelDrawing = { _, _, _ -> })
        setContent { DittoScreen(workspace) }
        settle()

        val arrowTag = "$DRAG_HANDLE:${HandleName.DISTANCE}"
        val atC0 = positionOf(arrowTag)
        session.view.camera = START.orbited(TURN, 0.0)
        stepFrame()
        assertNotEquals(atC0, positionOf(arrowTag), "overlays did not follow the live camera without a shared surface")
    }

    private fun ComposeUiTest.positionOf(tag: String): Offset = onNodeWithTag(tag).fetchSemanticsNode().positionInRoot

    private fun ComposeUiTest.stepFrame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.settle() {
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    private fun differentPixels(a: PixelMap, b: PixelMap): Int {
        assertEquals(a.width, b.width)
        assertEquals(a.height, b.height)
        var diff = 0
        for (y in 0 until a.height) {
            for (x in 0 until a.width) {
                if (a[x, y] != b[x, y]) diff++
            }
        }
        return diff
    }

    private companion object {
        const val SETTLE_FRAMES = 3
        const val TURN = 0.6

        // Aimed off the block's middle: the top face's arrow stands on the axis there, where a turn does not move it.
        val START = Camera(Vec3(30.0, 10.0, 5.0), 80.0, yaw = 0.4, pitch = 0.5)
    }
}
