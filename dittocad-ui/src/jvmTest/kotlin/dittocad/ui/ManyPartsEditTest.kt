package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import java.lang.management.ManagementFactory
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A step of a chamfer's size changed, in one part of many, costs the engine about the same however many other parts
 * stand about it: the parts it cannot change are neither evaluated again nor placed again for the view (the RC buggy's
 * 642, 2026-11-20). Counted in parts evaluated and in bytes the engine's thread allocates, never timed.
 */
@Alone
class ManyPartsEditTest {
    private class Costs(val evaluated: Int, val bytes: Long)

    private fun anEdit(parts: Int): Costs {
        val blocks = (1..parts).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i")
        }
        val places = blocks.mapIndexed { i, part -> PartPlace(part.id, listOf(i % ROW * 30.0, i / ROW * 30.0, 0.0)) }
        var engineThread: Thread? = null
        val engineRuns = Executors.newSingleThreadExecutor { work -> Thread(work, "engine").also { engineThread = it } }
        val handed = ConcurrentLinkedQueue<() -> Unit>()
        val engines = EngineThread(deliver = { handed.add(it) }, engine = engineRuns)
        val session = Session(
            Document(parts = blocks, nextPart = parts + 1, places = places),
            "blocks",
            null,
            engines,
        )
        val settle = { while (session.evaluating || handed.isNotEmpty()) handed.poll()?.invoke() ?: Thread.sleep(1) }
        settle()
        session.view.enterPart(blocks.first().id)
        settle()
        val shown = session.view.shown.bodies.first { session.view.drawing.partOf(it.id) == blocks.first().id }
        session.view.select(FaceKey(shown.id, shown.body.faces.first()))
        val chamfer = checkNotNull(session.chamferPickedEdge("0.5 mm"))
        settle()
        var step = 0
        val edit = {
            step++
            val size = "%.2f mm".format(SMALLEST + STEP * (step % SIZES))
            session.update(chamfer) { feature ->
                (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) } ?: feature
            }
            settle()
        }
        session.beginGesture()
        repeat(WARM_UP) { edit() }
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val engine = checkNotNull(engineThread).id
        val start = threads.getThreadAllocatedBytes(engine)
        val evaluated = session.partsEvaluated
        repeat(EDITS) { edit() }
        val costs = Costs(session.partsEvaluated - evaluated, (threads.getThreadAllocatedBytes(engine) - start) / EDITS)
        session.endGesture()
        engines.close()
        return costs
    }

    @Test
    fun anEditOfOnePartCostsTheEngineAboutTheSameAmongManyPartsAsAmongFew() {
        val few = anEdit(FEW)
        val many = anEdit(MANY)
        println("an edit's engine work: ${few.bytes} bytes among $FEW parts, ${many.bytes} among $MANY")
        assertEquals(EDITS, few.evaluated, "parts evaluated among $FEW")
        assertEquals(EDITS, many.evaluated, "parts evaluated among $MANY")
        val perPart = (many.bytes - few.bytes) / (MANY - FEW)
        assertTrue(perPart < PER_PART, "each part more costs an edit $perPart bytes, over $PER_PART")
    }

    private companion object {
        const val FEW = 10
        const val MANY = 300
        const val ROW = 25
        const val WARM_UP = 20
        const val EDITS = 40
        const val SMALLEST = 0.3
        const val STEP = 0.05
        const val SIZES = 10
        const val PER_PART = 1_200L
    }
}
