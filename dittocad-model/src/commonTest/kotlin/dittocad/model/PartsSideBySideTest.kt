package dittocad.model

import dittocad.kernel.Tasks
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.sphere
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A document's parts that read nothing of each other are evaluated side by side, all handed out at once, each as it is
 * evaluated alone: the RC buggy's hundreds of parts were made one after another on one processor (2026-12-03).
 */
class PartsSideBySideTest {
    /** Tasks run one by one, the most handed out at once counted. */
    private class Counted : Tasks {
        var most = 0

        override fun <T> all(work: List<() -> T>): List<T> = work.also { most = maxOf(most, it.size) }.map { it() }
    }

    private val document = (1..PARTS).fold(Document.of(Part())) { document, k ->
        val (added, id) = document.addingPart("ball $k")
        added.updatingPart(id) { it.adding("ball", sphere("$k mm")).first }
    }
    private val parts: List<PartId> = document.parts.drop(1).map { it.id }

    @Test
    fun partsAreHandedOutAtOnceAndMadeAsEachAlone() {
        val tasks = Counted()
        val together = Evaluator(tasks = tasks).evaluateAllAsMade(document, parts)
        assertEquals(PARTS, tasks.most, "parts handed out at once")
        val alone = Evaluator()
        parts.forEach { part ->
            val (a, b) = checkNotNull(together[part]) to checkNotNull(alone.evaluateAsMade(document, part))
            assertEquals(b.bodies.keys, a.bodies.keys, "volumes of $part")
            val sizes = { e: Evaluation -> e.bodies.values.map { it.solid.properties.volume } }
            assertEquals(sizes(b), sizes(a), "sizes of $part")
        }
    }

    @Test
    fun eachPartIsEvaluatedOnce() {
        val evaluator = Evaluator()
        evaluator.evaluateAllAsMade(document, parts)
        assertEquals(PARTS, evaluator.partRuns, "parts evaluated")
    }

    private companion object {
        const val PARTS = 4
    }
}
