package dittocad.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What a frame of the window costs the garbage collector while a chamfer in one part of many is picked, the view
 * turned, and its size edited, counted in bytes on every thread, never timed, the least of a few batches: the same
 * among 600 parts held in assemblies as among 30 (PERF-14: the RC buggy's window worked about 10 ms a frame editing
 * a chamfer, 2026-11-20).
 */
@OptIn(ExperimentalTestApi::class)
@Alone
class ManyPartsWindowGarbageTest {
    private class Costs(val turning: Long, val editing: Long)

    private fun costs(parts: Int): Costs {
        var costs: Costs? = null
        uiTest {
            val blocks = (1..parts).map { i ->
                Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                    .copy(id = PartId("P$i"), name = "Part $i", assembly = AssemblyId("A${(i - 1) / HELD}"))
            }
            // The buggy's shape: parts held in assemblies, those held in assemblies of their own.
            val held = (0..(parts - 1) / HELD).map { a ->
                Assembly(AssemblyId("A$a"), "Assembly $a", parent = AssemblyId("G${a / HELD}"))
            }
            val groups = (0..(parts - 1) / HELD / HELD).map { g -> Assembly(AssemblyId("G$g"), "Group $g") }
            val places = blocks.mapIndexed { i, part -> PartPlace(part.id, listOf(i % ROW * 30.0, i / ROW * 30.0, 0.0)) }
            val session = Session(Document(parts = blocks, nextPart = parts + 1, places = places, assemblies = groups + held), "blocks")
            val workspace = Workspace(session)
            setContent { DittoScreen(workspace) }
            settle()
            session.view.enterPart(blocks.first().id)
            settle()
            val shown = session.view.shown.bodies.first { session.view.drawing.partOf(it.id) == blocks.first().id }
            session.view.select(FaceKey(shown.id, shown.body.faces.first()))
            val chamfer = checkNotNull(session.chamferPickedEdge("0.5 mm"))
            settle()
            val camera = session.view.camera
            var step = 0
            val turning = perFrame {
                session.view.camera = camera.orbited(ORBIT * ++step, 0.0)
                mainClock.advanceTimeByFrame()
                waitForIdle()
            }
            session.beginGesture()
            val editing = perFrame {
                val size = "%.2f mm".format(SMALLEST + STEP * (++step % SIZES))
                session.update(chamfer) { feature ->
                    (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) } ?: feature
                }
                mainClock.advanceTimeByFrame()
                waitForIdle()
            }
            session.endGesture()
            costs = Costs(turning, editing)
        }
        return checkNotNull(costs)
    }

    @Test
    fun aChamferEditedAmongManyPartsCostsTheWindowAsAmongFew() {
        val few = costs(FEW)
        val many = costs(MANY)
        println("turning with a chamfer picked: ${few.turning} bytes a frame among $FEW parts, ${many.turning} among $MANY")
        println("a chamfer's size edited: ${few.editing} bytes a frame among $FEW parts, ${many.editing} among $MANY")
        val turning = (many.turning - few.turning) / (MANY - FEW)
        val editing = (many.editing - few.editing) / (MANY - FEW)
        assertTrue(turning < PER_PART, "each part more costs a frame of the view turning $turning bytes, over $PER_PART")
        assertTrue(editing < PER_PART, "each part more costs a frame of the chamfer edited $editing bytes, over $PER_PART")
    }

    /**
     * The bytes a run of [frame] allocates, the least of [BATCHES] batches of [FRAMES]: the work a frame does, whatever
     * else the machine is doing. Under load the compiler lags, so a batch run before the frame's code is compiled
     * allocates what compiled code does not, and another thread's work can fall in a batch; neither is the frame's.
     */
    private fun perFrame(frame: () -> Unit): Long {
        repeat(WARM_UP) { frame() }
        return (1..BATCHES).minOf {
            val start = allocated()
            repeat(FRAMES) { frame() }
            (allocated() - start) / FRAMES
        }
    }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(threads.allThreadIds).filter { it > 0 }.sum()
    }

    private fun ComposeUiTest.settle() {
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    private companion object {
        const val FEW = 30
        const val MANY = 600
        const val ROW = 25
        const val HELD = 10
        const val ORBIT = 0.01
        const val WARM_UP = 60
        const val FRAMES = 30
        const val BATCHES = 3
        const val SMALLEST = 0.3
        const val STEP = 0.05
        const val SIZES = 10

        /**
         * The most each part more may cost a frame, every thread's bytes counted: about nothing measured on 2026-12-03
         * (34 to 40 KB a frame turning, 0.6 MB a step edited, among 30 parts and among 600 alike), with room for the
         * collector's and the test's own noise.
         */
        const val PER_PART = 60L
    }
}
