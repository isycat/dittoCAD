package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What picking a face costs the window, 58 volumes shown, counted in bytes on every thread, never timed: the
 * inspector, the sizes and handles on the model and the marks lit for the new face, once the JIT has compiled them.
 */
@OptIn(ExperimentalTestApi::class)
@Alone
class PickGarbageTest {
    @Test
    fun pickingAFaceAllocatesLittle() {
        var part = Part()
        repeat(VOLUMES) { i ->
            val at = listOf("${i % ROW * 30} mm", "${i / ROW * 30} mm", "0 mm")
            part = part.adding("block $i", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = at)).first
        }
        picking(Session(part, "blocks"), "$VOLUMES volumes", WARM_UP, PICKS, PICK_BYTES)
    }

    /**
     * One body of as many faces as the tools thread's 729-face file: what a pick costs grew with the picked body's
     * faces, its walls and sides found again for every pick (10.5 MB a pick on 2026-11-17).
     */
    @Test
    fun pickingAFaceOfAManyFacedBodyAllocatesLittle() {
        val corners = (0 until SIDES).map { i -> (2 * PI * i / SIDES).let { 100 * cos(it) to 100 * sin(it) } }
        val (withSketch, sketch) = Part().adding("outline", SketchFeature(lines(corners, closed = true)))
        val part = withSketch.adding("prism", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")).first
        picking(Session(part, "prism"), "a prism of ${SIDES + 2} faces", PRISM_PICKS, PRISM_PICKS, PRISM_PICK_BYTES)
    }

    private fun picking(session: Session, what: String, warmUp: Int, picks: Int, budget: Long) = uiTest {
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        val faces = session.scene.faces
        val pick = { index: Int ->
            session.view.select(faces[index * STRIDE % faces.size])
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        val first = System.nanoTime()
        pick(0)
        println("the first face of $what picked in ${(System.nanoTime() - first) / 1_000_000} ms")
        repeat(warmUp, pick)
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val allocated = { threads.getThreadAllocatedBytes(threads.allThreadIds).filter { it > 0 }.sum() }
        val start = allocated()
        repeat(picks) { pick(warmUp + it) }
        val each = (allocated() - start) / picks
        println("picking a face of $what: $each bytes a pick")
        assertTrue(each < budget, "a face of $what picked allocates $each bytes, over $budget")
    }

    private companion object {
        const val VOLUMES = 58
        const val SIDES = 727
        const val ROW = 10
        const val STRIDE = 7
        const val WARM_UP = 300
        const val PICKS = 400
        const val PRISM_PICKS = 100

        /**
         * The most a face picked may allocate, about 1.5 times the 470 KB measured on 2026-11-17 (530 KB while the same
         * drawing made again counted as a change, and which bodies each feature made was worked out again for it). Most
         * of it is Compose's own: the inspector's fields and the overlays composed for the new face.
         */
        const val PICK_BYTES = 700_000L

        /** About 1.5 times the 630 KB a prism's face cost on 2026-11-17, from 10.5 MB while its walls were found again each pick. */
        const val PRISM_PICK_BYTES = 950_000L
    }
}
