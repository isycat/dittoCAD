package dittocad.code.kotlin

import dittocad.code.Checked
import dittocad.code.FaceValue
import dittocad.code.Frontend
import dittocad.code.Script
import dittocad.code.units.Quantity
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A code feature costs an edit elsewhere no more than an extrusion does (regression rule: adjusting a cylinder
 * that cuts through 5000 code elements "should not cost any more than if they were 5000 extrudes"): its script is
 * neither run nor read again, and the evaluator computes as many features as it would for extrusions.
 */
class CodeAtScaleTest {
    /** The front end, counting what the evaluator asks of it. */
    private class Counting(private val scripts: Frontend = KotlinScripts()) : Frontend by scripts {
        var runs = 0
        var reads = 0

        override fun run(source: String, parameters: Map<String, Quantity>, faces: Map<String, FaceValue>): Checked<Script> =
            scripts.run(source, parameters, faces).also { runs++ }

        override fun readNames(source: String): Set<String> = scripts.readNames(source).also { reads++ }
    }

    /** [count] blocks in a row, written as code or drawn as extrusions, and a hole of [radius] through the first. */
    private fun blocks(count: Int, code: Boolean, radius: String): Part = (0 until count).fold(Part()) { document, i ->
        val definition = if (code) {
            CodeFeature("volume(\"b\", box(8.mm, 8.mm, 8.mm).move(${i * 10}.mm, 0.mm, 0.mm))")
        } else {
            ExtrudeFeature(ProfileDefinition.Rectangle("8 mm", "8 mm"), "8 mm", origin = listOf("${i * 10} mm", "0 mm", "0 mm"))
        }
        document.adding("block $i", definition).first
    }.adding("hole", hole(radius)).first

    private fun hole(radius: String) = ExtrudeFeature(
        ProfileDefinition.Circle(radius),
        "-20 mm",
        origin = listOf("4 mm", "4 mm", "10 mm"),
        operation = Operation.Cut(),
    )

    @Test
    fun anEditElsewhereNeitherRunsNorReadsAnyScript() {
        val front = Counting()
        val evaluator = Evaluator(scripts = front)
        evaluator.evaluate(blocks(BLOCKS, code = true, radius = "1 mm"))
        val (runs, reads) = front.runs to front.reads
        assertEquals(BLOCKS, runs)
        listOf("2 mm", "3 mm", "1.5 mm").forEach { radius ->
            assertEquals(emptyList(), evaluator.evaluate(blocks(BLOCKS, code = true, radius)).problems)
        }
        assertEquals(runs, front.runs, "no script ran again")
        assertEquals(reads, front.reads, "no script was read again")
    }

    @Test
    fun anEditElsewhereComputesNoMoreForCodeThanForExtrusions() {
        fun computed(code: Boolean): Int {
            val evaluator = Evaluator(scripts = KotlinScripts())
            evaluator.evaluate(blocks(BLOCKS, code, radius = "1 mm"))
            val before = evaluator.computations to evaluator.instructionsBuilt
            evaluator.evaluate(blocks(BLOCKS, code, radius = "2 mm"))
            return (evaluator.computations - before.first) + (evaluator.instructionsBuilt - before.second)
        }
        assertEquals(computed(code = false), computed(code = true))
    }

    private companion object {
        const val BLOCKS = 40
    }
}
