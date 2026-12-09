package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import java.lang.management.ManagementFactory
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A frame of a chamfer's size changed as the view turns, in one part of many, costs the window the same however many
 * other parts stand about it: what it makes again is the part edited's and the view's, never a list or a map of every
 * part (the RC buggy's 642, 2026-11-20). Counted in bytes the window's thread allocates, never timed.
 */
@OptIn(ExperimentalTestApi::class)
@Alone
class ManyPartsFrameTest {
    private fun bytesAFrame(parts: Int): Long {
        var each = 0L
        uiTest {
            val blocks = (1..parts).map { i ->
                Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                    .copy(id = PartId("P$i"), name = "Part $i")
            }
            val places = blocks.mapIndexed { i, part -> PartPlace(part.id, listOf(i % ROW * 30.0, i / ROW * 30.0, 0.0)) }
            // Evaluated behind the window, as the app evaluates, its results handed over at the start of a frame.
            val handed = LinkedBlockingQueue<() -> Unit>()
            val engine = EngineThread(deliver = { handed.add(it) })
            val session = Session(Document(parts = blocks, nextPart = parts + 1, places = places), "blocks", null, engine)
            val take = {
                mainClock.advanceTimeByFrame()
                waitForIdle()
                generateSequence { handed.poll() }.forEach { it() }
            }
            // A frame for each result handed over, waited for while none has come: never a frame spun while the engine works.
            val settle = { more: () -> Boolean ->
                while (session.evaluating || handed.isNotEmpty() || more()) {
                    if (handed.isEmpty()) handed.take().let { first -> first() }
                    take()
                }
            }
            settle { session.scene.faces.isEmpty() }
            val workspace = Workspace(session)
            setContent { DittoScreen(workspace) }
            waitForIdle()
            session.view.enterPart(blocks.first().id)
            take()
            val shown = session.view.shown.bodies.first { session.view.drawing.partOf(it.id) == blocks.first().id }
            session.view.select(FaceKey(shown.id, shown.body.faces.first()))
            val chamfer = checkNotNull(session.chamferPickedEdge("0.5 mm"))
            settle { false }
            var step = 0
            val frame = {
                step++
                session.view.camera = session.view.camera.orbited(ORBIT, 0.0)
                if (step % 2 == 0) {
                    val size = "%.2f mm".format(SMALLEST + STEP * (step / 2 % SIZES))
                    session.update(chamfer) { feature ->
                        (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) } ?: feature
                    }
                }
                // What the engine made for the step handed over before the frame, as the window's frame takes it: waited
                // for, so each frame takes the same.
                while (session.evaluating || handed.isNotEmpty()) handed.take()()
                mainClock.advanceTimeByFrame()
                waitForIdle()
            }
            session.beginGesture()
            repeat(WARM_UP) { frame() }
            val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
            val start = threads.currentThreadAllocatedBytes
            repeat(FRAMES) { frame() }
            each = (threads.currentThreadAllocatedBytes - start) / FRAMES
            session.endGesture()
            engine.close()
        }
        return each
    }

    @Test
    fun aFrameOfAChamferEditedCostsTheSameAmongManyPartsAsAmongFew() {
        val few = bytesAFrame(FEW)
        val many = bytesAFrame(MANY)
        println("a frame of a chamfer edited while turning: $few bytes among $FEW parts, $many among $MANY")
        val perPart = (many - few) / (MANY - FEW)
        assertTrue(perPart < PER_PART, "each part more costs a frame $perPart bytes, over $PER_PART")
    }

    private companion object {
        const val FEW = 10
        const val MANY = 300
        const val ROW = 25
        const val ORBIT = 0.01
        const val WARM_UP = 40
        const val FRAMES = 40
        const val SMALLEST = 0.3
        const val STEP = 0.05
        const val SIZES = 10
        const val PER_PART = 40L
    }
}
