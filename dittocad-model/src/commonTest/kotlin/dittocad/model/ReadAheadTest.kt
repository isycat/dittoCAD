package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.kernel.Tasks
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A file opened as an assembly is a document of many parts, each importing its own solid's file. Evaluated part by part,
 * each part read its files alone, one part after another: the RC buggy file's 91 solids took 1.1 s to evaluate on 16
 * processors where they read in 0.3 s side by side. Read ahead, every part's files go to the tasks at once, each read
 * once, and evaluating the parts reads none again.
 */
class ReadAheadTest {
    /** Tasks that run one after another and count how many pieces of work each call was given. */
    private class Counting : Tasks {
        val calls = ArrayList<Int>()

        override fun <T> all(work: List<() -> T>): List<T> {
            calls += work.size
            return work.map { it() }
        }
    }

    @Test
    fun everyPartsFilesAreReadAtOnceAndOnce() {
        val solids = listOf("base" to Vec3(40.0, 30.0, 5.0), "block" to Vec3(10.0, 4.0, 2.0), "pin" to Vec3(2.0, 2.0, 9.0))
        val text = StepExport.writeAssembly(
            "stand",
            solids.map { (name, size) -> StepPart(name, listOf(StepSolid(name, Solids.box(size, name, Frame.WORLD).orThrow()))) },
            "2026-11-16T00:00:00",
        )
        val document = StepDocuments.read(text, "stand.step").document
        val tasks = Counting()
        val evaluator = Evaluator(tasks = tasks)
        evaluator.readAhead(document)
        assertEquals(solids.size, evaluator.filesRead, "each solid's file read once")
        assertEquals(solids.size, tasks.calls.firstOrNull(), "all of them handed to the tasks in one call: ${tasks.calls}")
        document.parts.forEach { evaluator.evaluate(document, it.id) }
        assertEquals(solids.size, evaluator.filesRead, "evaluating the parts reads no file again")
        // An edit of one part, as each step of a drag is evaluated, looks over that part's files alone.
        val looked = evaluator.partsLookedOver
        val edited = document.parts.first()
        val next = document.copy(parts = listOf(edited.copy(name = "${edited.name} edited")) + document.parts.drop(1))
        evaluator.readAhead(next)
        evaluator.readAhead(next)
        assertEquals(looked + 1, evaluator.partsLookedOver, "parts looked over for an edit of one, read ahead twice")
        assertEquals(solids.size, evaluator.filesRead, "nothing read again")
    }
}
