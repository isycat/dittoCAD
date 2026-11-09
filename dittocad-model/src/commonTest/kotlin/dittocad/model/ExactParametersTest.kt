package dittocad.model

import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluator
import dittocad.numbers.Notation
import dittocad.numbers.Precision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** A part's parameters keep their values exactly, as their definitions give them, beside the doubles evaluation caches. */
class ExactParametersTest {
    @Test
    fun parametersAreExactThroughWhatTheyRead() {
        val part = Part().withParameter("inch", "1 in").withParameter("third", "inch / 3").withParameter("grown", "exp(1) * 1 mm")
            .withParameter("after", "third + grown")
        val values = Evaluator().evaluate(part).parameters
        val typed = Notation(precision = Precision.TYPED)
        assertEquals("25.4 mm", values.exact.getValue("inch").written(typed))
        assertEquals("8.46666666666667 mm", values.exact.getValue("third").written(typed))
        assertFalse("grown" in values.exact, "e is computed only in binary")
        assertFalse("after" in values.exact, "nor what reads it")
        assertEquals(setOf("inch", "third", "grown", "after"), values.inScope.keys, "every one still has its double")
    }
}
