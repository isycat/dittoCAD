package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What picking a face costs the window, 58 volumes shown, counted in bytes on every thread, never timed: the
 * inspector, the sizes and handles on the model and the marks lit for the new face, once the JIT has compiled them.
 */
@OptIn(ExperimentalTestApi::class)
class PickGarbageTest {
    @Test
    fun pickingAFaceAllocatesLittle() = uiTest {
        var part = Part()
        repeat(VOLUMES) { i ->
            val at = listOf("${i % ROW * 30} mm", "${i / ROW * 30} mm", "0 mm")
            part = part.adding("block $i", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = at)).first
        }
        val session = Session(part, "blocks")
        val workspace = Workspace(session)
        setContent { App(workspace) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        val faces = session.scene.faces
        val pick = { index: Int ->
            session.view.select(faces[index * STRIDE % faces.size])
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        repeat(WARM_UP, pick)
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val allocated = { threads.getThreadAllocatedBytes(threads.allThreadIds).filter { it > 0 }.sum() }
        val start = allocated()
        repeat(PICKS) { pick(WARM_UP + it) }
        val each = (allocated() - start) / PICKS
        println("picking a face of $VOLUMES volumes: $each bytes a pick")
        assertTrue(each < PICK_BYTES, "a face picked allocates $each bytes, over $PICK_BYTES")
    }

    private companion object {
        const val VOLUMES = 58
        const val ROW = 10
        const val STRIDE = 7
        const val WARM_UP = 300
        const val PICKS = 400

        /**
         * The most a face picked may allocate, about 1.5 times the 470 KB measured on 2026-11-17 (530 KB while the same
         * drawing made again counted as a change, and which bodies each feature made was worked out again for it). Most
         * of it is Compose's own: the inspector's fields and the overlays composed for the new face.
         */
        const val PICK_BYTES = 700_000L
    }
}
