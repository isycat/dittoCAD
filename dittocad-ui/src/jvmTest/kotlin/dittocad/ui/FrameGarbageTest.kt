package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a frame of the interface costs the garbage collector while the view is turned or the pointer moves over the
 * model, on every thread together, counted in bytes, never timed: each collection the garbage brings stops or slows
 * the window, and on the reference Wabeco part G1's young collections were its dropped frames (frame pacing baseline,
 * 2026-11-17). The model drawn on the GPU is FrameAllocationTest's; this is the rest of the window.
 */
@OptIn(ExperimentalTestApi::class)
@Alone
class FrameGarbageTest {
    @Test
    fun turningTheViewAllocatesLittleAFrame() = turning(picked = false, TURN_BYTES)

    /** A face picked, its sizes and handles follow the view: placed again each frame, casting rays to keep clear. */
    @Test
    fun turningTheViewWithAFacePickedAllocatesLittleAFrame() = turning(picked = true, TURN_PICKED_BYTES)

    private fun turning(picked: Boolean, budget: Long) = uiTest {
        val session = blocks()
        if (picked) session.view.select(session.scene.faces.first())
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        settle()
        val camera = session.view.camera
        var step = 0
        repeat(WARM_UP) {
            session.view.camera = camera.orbited(ORBIT * ++step, 0.0)
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        val middles = Located.middlesMade
        val sizes = MainGroupsKept.made
        val befores = session.view.beforeMoves.found
        val fields = PanelWork.by[FACE_SIZE_FIELDS]
        val sets = session.view.highlighted.setsMade
        val places = session.view.placesKept.found
        val each = perFrame {
            session.view.camera = camera.orbited(ORBIT * ++step, 0.0)
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        // A picked face's handle stands on its middle, worked out once: every caller finds it kept (1.1 MB a frame of a
        // key ring file while two of them worked it out again each frame).
        assertEquals(middles, Located.middlesMade, "the picked face's middle was worked out again as the view turned")
        // Its main sizes are the same whichever way the view looks: kept, never worked out again as it turns.
        assertEquals(sizes, MainGroupsKept.made, "the picked face's main sizes were worked out again as the view turned")
        // What the face's handle moves from orders the whole part: found once, never again as the view turns.
        assertEquals(befores, session.view.beforeMoves.found, "the body before the face's move was found again as the view turned")
        assertEquals(fields, PanelWork.by[FACE_SIZE_FIELDS], "the inspector's face sizes were worked out again as the view turned")
        // What the picked faces are, as a set, is the same whichever way the view looks (report 628): never made again
        // as it turns.
        assertEquals(sets, session.view.highlighted.setsMade, "the picked faces were made a set again as the view turned")
        // Where the picked face's volume stands, and its holders, read from their expressions once (the RC buggy's 5 MB
        // of 18 while a chamfer's sizes followed the view, 2026-11-20).
        assertEquals(places, session.view.placesKept.found, "places were worked out again as the view turned")
        println("turning the view of $VOLUMES volumes, a face picked $picked: $each bytes a frame")
        assertTrue(each < budget, "a frame of the view turning, a face picked $picked, allocates $each bytes, over $budget")
    }

    /** A volume picked, its net volume is written on the model where it was, never worked out again as the view turns (628). */
    @Test
    fun turningTheViewWithAVolumePickedWorksOutItsVolumeOnce() = uiTest {
        val session = blocks()
        session.view.select(Selection.Body(session.evaluation.bodies.keys.first()))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        settle()
        val camera = session.view.camera
        val before = NetVolumeWork.times
        repeat(FRAMES) { step ->
            session.view.camera = camera.orbited(ORBIT * step, 0.0)
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        assertEquals(before, NetVolumeWork.times, "the picked volume's net volume was worked out again as the view turned")
    }

    @Test
    fun hoveringTheModelAllocatesLittleAFrame() = uiTest {
        val session = blocks()
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        settle()
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        var step = 0
        // The moves of each run handed over at once, a frame apart, as the window gets them: asked one at a time,
        // finding the view again for each made the test's own garbage several times the window's.
        val sweep = { moves: Int ->
            view.performMouseInput {
                repeat(moves) {
                    // Back and forth across the blocks, a few pixels a frame, as a hand moves the mouse.
                    val x = size.width * (0.2f + 0.6f * ((++step % SWEEP) / SWEEP.toFloat()))
                    moveTo(Offset(x, size.height * 0.5f), delayMillis = FRAME_MILLIS)
                }
            }
            waitForIdle()
        }
        // Warmed longer than a turn: the hover's path, through the host's window and dittoCAD's, is compiled later by the JIT.
        sweep(HOVER_WARM_UP)
        val looked = session.view.hoverPicks
        val start = allocated()
        sweep(FRAMES)
        val each = (allocated() - start) / FRAMES
        assertTrue(session.view.hoverPicks - looked >= FRAMES / 2, "the pointer was looked under ${session.view.hoverPicks - looked} times")
        println("hovering over $VOLUMES volumes: $each bytes a frame")
        assertTrue(each < HOVER_BYTES, "a frame of the pointer moving over the model allocates $each bytes, over $HOVER_BYTES")
    }

    /** The bytes every thread allocates for each run of [frame], once [WARM_UP] runs have let the JIT compile it. */
    private fun perFrame(frame: () -> Unit): Long {
        repeat(WARM_UP) { frame() }
        val start = allocated()
        repeat(FRAMES) { frame() }
        return (allocated() - start) / FRAMES
    }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(threads.allThreadIds).filter { it > 0 }.sum()
    }

    /** [VOLUMES] blocks in rows of ten, as many as the reference Wabeco support meshes. */
    private fun blocks(): Session {
        var part = Part()
        repeat(VOLUMES) { i ->
            val at = listOf("${i % ROW * 30} mm", "${i / ROW * 30} mm", "0 mm")
            part = part.adding("block $i", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = at)).first
        }
        return Session(part, "blocks")
    }

    private fun ComposeUiTest.settle() {
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    private companion object {
        const val VOLUMES = 58
        const val ROW = 10
        const val ORBIT = 0.01
        const val SWEEP = 40
        const val WARM_UP = 500
        const val HOVER_WARM_UP = 1500
        const val FRAMES = 300
        const val FRAME_MILLIS = 16L

        /**
         * The most a frame of the view turning may allocate, about 1.5 times what was measured on 2026-11-17: 12.6 KB with
         * nothing picked, the view cube, Compose's snapshots and the test's own (34 KB while the view cube made lists, points and paths each
         * frame); 135 KB with a face picked, its sizes and handles placed again for the view (260 KB before the face
         * lookups were kept and the rays' searches stopped boxing).
         */
        const val TURN_BYTES = 19_000L
        const val TURN_PICKED_BYTES = 200_000L

        /**
         * The most a frame of the pointer moving may allocate, the test's own mouse events counted, about 12 KB of it:
         * 30 KB measured on 2026-11-17, from 50 KB while each body the pointer's ray was asked of made lists of its own.
         */
        const val HOVER_BYTES = 45_000L
    }
}
